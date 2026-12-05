package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class PodState {
  OK,
  WARN,
  FAIL,
  PENDING,

  /** Finished (Completed, Evicted): it runs nothing and is left out of the picture. */
  DONE,
}

/**
 * One pod as the API's Table view prints it, the line `kubectl get pods` shows: a fraction of
 * the full object, so a whole cluster's pods load fast on a slow link.
 */
data class PodSummary(
  val namespace: String,
  val name: String,
  val node: String?,
  val status: String,
  val ready: Int,
  val containers: Int,
  val restarts: Int,
  /** The pod's IP, as the IP column prints it; null before one is assigned. */
  val ip: String? = null,
  /** How long ago a container last restarted, as recent servers print it ("3 (2m ago)"); null when not printed. */
  val lastRestart: java.time.Duration? = null,
  /** Labels, owners and creation time, which the Table sends along each row. */
  val meta: PodMeta = PodMeta(),
) {
  /**
   * Between two crashes a crash-looping container runs for a moment and the line reads Running:
   * restarts that keep coming count as the loop they are, so the pod does not drop off and back.
   */
  val crashLooping: Boolean
    get() = status == "Running" && restarts >= LOOP_RESTARTS && lastRestart != null && lastRestart < LOOP_WINDOW

  val state: PodState
    get() {
      val reason = if (crashLooping) CRASH_LOOP else status.removePrefix("Init:")
      return when {
        status == "Completed" || status == "Evicted" -> PodState.DONE
        reason in KubePod.FAILING_WAIT_REASONS || reason == "Error" || reason == "OOMKilled" -> PodState.FAIL
        status.startsWith("Init:") || status in PENDING -> PodState.PENDING
        status == "Running" && ready < containers -> PodState.WARN
        status == "Running" -> PodState.OK
        else -> PodState.WARN
      }
    }

  /** Pending with no machine: the scheduler could not place it yet. */
  val unscheduled: Boolean
    get() = node == null

  /**
   * A [KubePod] carrying what the line tells (phase, readiness, restarts, the failing reason,
   * unscheduled), so the logic written for whole pods runs on it. Container names and the
   * scheduler's message are not in the line: read the whole pod where they matter.
   */
  fun asPod(): KubePod {
    val reason = if (crashLooping) CRASH_LOOP else status.removePrefix("Init:")
    val phase =
      when {
        status == "Completed" -> "Succeeded"
        status == "Error" || status == "Evicted" -> "Failed"
        state == PodState.PENDING && status != "Terminating" -> "Pending"
        else -> "Running"
      }
    val first =
      when {
        reason in KubePod.FAILING_WAIT_REASONS -> ContainerState(waiting = StateWaiting(reason))
        reason == "Error" || reason == "OOMKilled" -> ContainerState(terminated = StateTerminated(reason = reason, exitCode = 1))
        else -> ContainerState(running = StateRunning())
      }
    val statuses = List(containers.coerceAtLeast(1)) { i -> ContainerStatus(ready = i < ready, restartCount = if (i == 0) restarts else 0, state = if (i == 0) first else ContainerState(running = StateRunning())) }
    val scheduling = if (unscheduled && phase == "Pending") listOf(PodCondition("PodScheduled", "False", "Unschedulable")) else emptyList()
    return KubePod(meta.copy(name = name, namespace = namespace), PodSpec(nodeName = node), PodStatus(phase = phase, podIP = ip, containerStatuses = statuses, conditions = scheduling))
  }

  companion object {
    private val PENDING = setOf("Pending", "ContainerCreating", "PodInitializing", "Terminating")
    private const val CRASH_LOOP = "CrashLoopBackOff"
    const val LOOP_RESTARTS = 3
    val LOOP_WINDOW: java.time.Duration = java.time.Duration.ofMinutes(10)
  }
}

object PodTable {
  private val json = Json { ignoreUnknownKeys = true }
  private val AGE_PART = Regex("(\\d+)([dhms])")

  /** The age in "3 (2m45s ago)", the Restarts cell of recent servers; null without one. */
  fun restartAge(cell: String): java.time.Duration? {
    val inside = cell.substringAfter('(', "").substringBefore(" ago)", "").ifEmpty { return null }
    val parts = AGE_PART.findAll(inside).toList().ifEmpty { return null }
    return parts.fold(java.time.Duration.ZERO) { total, m ->
      val n = m.groupValues[1].toLong()
      total.plus(
        when (m.groupValues[2]) {
          "d" -> java.time.Duration.ofDays(n)
          "h" -> java.time.Duration.ofHours(n)
          "m" -> java.time.Duration.ofMinutes(n)
          else -> java.time.Duration.ofSeconds(n)
        }
      )
    }
  }

  /** Accept header that asks the API server for a Table instead of the objects. */
  const val ACCEPT = "application/json;as=Table;v=v1;g=meta.k8s.io,application/json"

  fun parse(text: String): List<PodSummary> {
    val table = json.parseToJsonElement(text).jsonObject
    val columns = table["columnDefinitions"]?.jsonArray.orEmpty().map { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty() }
    fun cell(cells: JsonArray, name: String) = columns.indexOf(name).takeIf { it >= 0 }?.let { cells.getOrNull(it) as? JsonPrimitive }
    return table["rows"]?.jsonArray.orEmpty().map { row ->
      val r = row.jsonObject
      val cells = r["cells"]?.jsonArray ?: JsonArray(emptyList())
      val meta = (r["object"] as? JsonObject)?.get("metadata")?.jsonObject
      val ready = cell(cells, "Ready")?.contentOrNull.orEmpty().split('/')
      PodSummary(
        namespace = meta?.get("namespace")?.jsonPrimitive?.contentOrNull.orEmpty(),
        name = cell(cells, "Name")?.contentOrNull ?: meta?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty(),
        node = cell(cells, "Node")?.contentOrNull?.takeIf { it.isNotEmpty() && it != "<none>" },
        ip = cell(cells, "IP")?.contentOrNull?.takeIf { it.isNotEmpty() && it != "<none>" },
        status = cell(cells, "Status")?.contentOrNull.orEmpty(),
        ready = ready.getOrNull(0)?.toIntOrNull() ?: 0,
        containers = ready.getOrNull(1)?.toIntOrNull() ?: 0,
        // Recent servers print "3 (2m ago)" where older ones print 3.
        restarts = cell(cells, "Restarts")?.let { it.intOrNull ?: it.contentOrNull?.substringBefore(' ')?.toIntOrNull() } ?: 0,
        lastRestart = cell(cells, "Restarts")?.contentOrNull?.let(::restartAge),
        meta = meta?.let { runCatching { json.decodeFromJsonElement(PodMeta.serializer(), it) }.getOrNull() } ?: PodMeta(),
      )
    }
  }
}
