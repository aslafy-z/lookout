package casa.nerds.lookout.kube

import java.io.InputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class PodState {
  OK,
  WARN,
  FAIL,
  PENDING,

  /** Terminating: on its way out, still on its machine, not trouble (Now lists one that stays). */
  LEAVING,

  /** Finished (Completed, Evicted with an owner that runs another, or ended and replaced): it runs nothing and is left out of the picture. */
  DONE,
}

/**
 * One pod as the API's Table view prints it, the line `kubectl get pods` shows: a fraction of
 * the full object, so a whole cluster's pods load fast on a slow link.
 */
@Serializable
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
  @Serializable(with = DurationMillis::class) val lastRestart: java.time.Duration? = null,
  /** Labels, owners and creation time, which the Table sends along each row. */
  val meta: PodMeta = PodMeta(),
  /** Its phase is Failed: it ended for good, which the line does not tell from a container that just crashed or completed ([mayHaveEnded]). */
  val ended: Boolean = false,
  /** Its machine restarted not long ago, and its containers with it ([PodTable.markMachines]). */
  val withMachine: Boolean = false,
  /** One of its readiness gates is not met, so it is not ready even with its containers ready ([KubePod.heldOut]). */
  val gateClosed: Boolean = false,
) {
  /**
   * Between two crashes a crash-looping container runs for a moment and the line reads Running:
   * restarts that keep coming count as the loop they are, so the pod does not drop off and back.
   * The restart of its machine is no crash, however many came before it.
   */
  @Transient val crashLooping: Boolean = !withMachine && status == "Running" && restarts >= LOOP_RESTARTS && lastRestart != null && lastRestart < LOOP_WINDOW

  /** Its containers completed, yet its phase is Failed: it was stopped from outside (its node shut down or evicted it, its deadline passed), and nothing owns it that would run another. */
  @Transient private val stopped: Boolean = ended && status == "Completed" && meta.ownerReferences.isEmpty()

  /** Worked out once, where the line is made: every list of a cluster's pods asks each of them. */
  @Transient val state: PodState = run {
    val reason = if (crashLooping) CRASH_LOOP else status.removePrefix("Init:")
    when {
      stopped -> PodState.FAIL
      status == "Completed" || status == KubePod.EVICTED && meta.ownerReferences.isNotEmpty() || ended && meta.ownedByReplicaSet -> PodState.DONE
      status == KubePod.EVICTED -> PodState.FAIL
      reason in KubePod.FAILING_WAIT_REASONS || reason == "Error" || reason == "OOMKilled" -> PodState.FAIL
      status == "Terminating" -> PodState.LEAVING
      status.startsWith("Init:") || status in PENDING -> PodState.PENDING
      status == "Running" && (ready < containers || gateClosed) -> PodState.WARN
      status == "Running" -> PodState.OK
      else -> PodState.WARN
    }
  }

  /** The status to show: a crash loop read while its container runs for a moment is told as the loop it is, and a pod stopped from outside by its phase. */
  val shownStatus: String
    get() = if (crashLooping) CRASH_LOOP else if (stopped) "Failed" else status

  /**
   * Its phase says what the line does not. A pod of a ReplicaSet whose containers all stopped
   * ("Error") ended, and was [KubePod.replaced], or is about to run again; one that nothing owns
   * and that completed did its work, or may be [KubePod.lost].
   */
  val mayHaveEnded: Boolean
    get() = if (meta.ownerReferences.isEmpty()) status == "Completed" else meta.ownedByReplicaSet && status != "Running" && (state == PodState.WARN || state == PodState.FAIL && status.removePrefix("Init:") !in KubePod.FAILING_WAIT_REASONS)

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
        stopped -> "Failed"
        status == "Completed" -> "Succeeded"
        ended -> "Failed"
        // Its phase was asked for, and is not Failed: its container runs again in a moment.
        status == "Error" && meta.ownedByReplicaSet -> "Running"
        status == "Error" || status == KubePod.EVICTED -> "Failed"
        state == PodState.PENDING -> "Pending"
        else -> "Running"
      }
    val first =
      when {
        reason in KubePod.FAILING_WAIT_REASONS -> ContainerState(waiting = StateWaiting(reason))
        reason == "Error" || reason == "OOMKilled" -> ContainerState(terminated = StateTerminated(reason = reason, exitCode = 1))
        phase == "Pending" && node != null -> ContainerState(waiting = StateWaiting(status))
        else -> ContainerState(running = StateRunning())
      }
    // That a container ended not long ago, though not how: enough to read the pod whole where that matters ([RepeatedFailures]).
    val before = if (status == "Running" && restarts >= RepeatedFailures.TIMES && lastRestart != null && lastRestart < RepeatedFailures.WINDOW) ContainerState(terminated = StateTerminated()) else ContainerState()
    val statuses = List(containers.coerceAtLeast(1)) { i -> ContainerStatus(ready = i < ready, restartCount = if (i == 0) restarts else 0, state = if (i == 0) first else ContainerState(running = StateRunning()), lastState = if (i == 0) before else ContainerState()) }
    val scheduling = if (unscheduled && phase == "Pending") listOf(PodCondition("PodScheduled", "False", if (status == KubePod.GATED) KubePod.GATED else "Unschedulable")) else emptyList()
    val held = if (gateClosed && phase == "Running") listOf(PodCondition("Ready", "False")) else emptyList()
    return KubePod(meta.copy(name = name, namespace = namespace), PodSpec(nodeName = node), PodStatus(phase = phase, reason = status.takeIf { it == KubePod.EVICTED }, podIP = ip, containerStatuses = statuses, conditions = scheduling + held))
  }

  companion object {
    private val PENDING = setOf("Pending", "ContainerCreating", "PodInitializing", KubePod.GATED)

    const val CRASH_LOOP = "CrashLoopBackOff"
    const val LOOP_RESTARTS = 3
    val LOOP_WINDOW: java.time.Duration = java.time.Duration.ofMinutes(10)
  }
}

object PodTable {
  private val json = KubeClient.json
  private val AGE_PART = Regex("(\\d+)([dhms])")

  /** The age in "3 (2m45s ago)", the Restarts cell of recent servers; null without one. */
  fun restartAge(cell: String): java.time.Duration? = span(cell.substringAfter('(', "").substringBefore(" ago)", ""))

  /** The time a cell prints as "2m45s"; null when it prints none. */
  private fun span(cell: String): java.time.Duration? {
    val parts = AGE_PART.findAll(cell).toList().ifEmpty { return null }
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

  /**
   * The rows of a Table answer. Read straight into the few fields a line needs, so what the
   * server sends along and Lookout never shows (annotations, managed fields: most of the answer)
   * is skipped without being built. An answer that does not fit that shape is read again
   * [leniently].
   */
  fun parse(text: String): List<PodSummary> =
    try {
      lines(json.decodeFromString(Table.serializer(), text))
    } catch (_: SerializationException) {
      leniently(text)
    }

  /** The lines of the Table [body] holds, read as it arrives; fails with a [SerializationException] on a row [leniently] would still read. */
  @OptIn(ExperimentalSerializationApi::class) fun read(body: InputStream): List<PodSummary> = lines(json.decodeFromStream(Table.serializer(), body))

  /** Pods of one machine that restarted lately from which it may be the machine that did. */
  private const val AT_ONCE = 3

  /** How long the pods of a machine that restarted may take to come back, one after the other. */
  private val SPREAD = java.time.Duration.ofMinutes(5)

  /**
   * [lines] with those of each machine that restarted within [PodSummary.LOOP_WINDOW] marked: [AT_ONCE] of its pods or more
   * restarted since, and none runs on from well before the first of them ([SPREAD]). [ages] are their Age cells: a pod that
   * came later has not restarted either. The pods of one namespace alone tell nothing of the machine: they may all miss the
   * same database.
   */
  private fun markMachines(lines: List<PodSummary>, ages: List<String?>): List<PodSummary> {
    if (lines.none { it.crashLooping }) return lines
    fun lately(line: PodSummary) = line.lastRestart?.takeIf { it < PodSummary.LOOP_WINDOW }
    val restarted =
      lines.zip(ages).groupBy { (line, _) -> line.node }.filter { (node, on) ->
        val since = on.mapNotNull { (line, _) -> lately(line) }
        val namespaces = on.mapNotNull { (line, _) -> line.namespace.takeIf { lately(line) != null } }.distinct()
        // For how long at least a pod has run, by its last restart, else by its age; null when neither is known.
        fun up(line: PodSummary, age: String?) = line.lastRestart ?: age?.let(::span)
        node != null && since.size >= AT_ONCE && namespaces.size > 1 && on.none { (line, age) -> line.status == "Running" && lately(line) == null && up(line, age).let { it == null || it > since.max() + SPREAD } }
      }
    return if (restarted.isEmpty()) lines else lines.map { if (it.node in restarted) it.copy(withMachine = true) else it }
  }

  private fun lines(table: Table): List<PodSummary> {
    val columns = table.columnDefinitions.map { it.name.orEmpty() }
    val name = columns.indexOf("Name")
    val ready = columns.indexOf("Ready")
    val status = columns.indexOf("Status")
    val restarts = columns.indexOf("Restarts")
    val ip = columns.indexOf("IP")
    val node = columns.indexOf("Node")
    val gates = columns.indexOf("Readiness Gates")
    val lines =
      table.rows.map { row ->
        fun cell(index: Int) = row.cells.getOrNull(index) as? JsonPrimitive
        val meta = row.source?.metadata
        summary(cell(name), cell(ready), cell(status), cell(restarts), cell(ip), cell(node), cell(gates), meta?.namespace, meta?.name, meta ?: PodMeta())
      }
    val age = columns.indexOf("Age")
    return markMachines(lines, table.rows.map { (it.cells.getOrNull(age) as? JsonPrimitive)?.contentOrNull })
  }

  /** Reads a Table through its JSON tree: a row whose metadata cannot be read keeps its cells. */
  internal fun leniently(text: String): List<PodSummary> {
    val table = json.parseToJsonElement(text).jsonObject
    val columns = table["columnDefinitions"]?.jsonArray.orEmpty().map { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty() }
    fun cell(cells: JsonArray, name: String) = columns.indexOf(name).takeIf { it >= 0 }?.let { cells.getOrNull(it) as? JsonPrimitive }
    val rows = table["rows"]?.jsonArray.orEmpty().map { it.jsonObject }
    fun cellsOf(row: JsonObject) = row["cells"]?.jsonArray ?: JsonArray(emptyList())
    val lines =
      rows.map { r ->
        val cells = cellsOf(r)
        val meta = (r["object"] as? JsonObject)?.get("metadata")?.jsonObject
        summary(
          cell(cells, "Name"), cell(cells, "Ready"), cell(cells, "Status"), cell(cells, "Restarts"), cell(cells, "IP"), cell(cells, "Node"), cell(cells, "Readiness Gates"),
          meta?.get("namespace")?.jsonPrimitive?.contentOrNull,
          meta?.get("name")?.jsonPrimitive?.contentOrNull,
          meta?.let { runCatching { json.decodeFromJsonElement(PodMeta.serializer(), it) }.getOrNull() } ?: PodMeta(),
        )
      }
    return markMachines(lines, rows.map { cell(cellsOf(it), "Age")?.contentOrNull })
  }

  /** One line from its cells; the name falls back to the one the row's object carries. */
  private fun summary(name: JsonPrimitive?, ready: JsonPrimitive?, status: JsonPrimitive?, restarts: JsonPrimitive?, ip: JsonPrimitive?, node: JsonPrimitive?, gates: JsonPrimitive?, namespace: String?, metaName: String?, meta: PodMeta): PodSummary {
    val counts = ready?.contentOrNull.orEmpty().split('/')
    return PodSummary(
      namespace = namespace.orEmpty(),
      name = name?.contentOrNull ?: metaName.orEmpty(),
      node = node?.contentOrNull?.takeIf { it.isNotEmpty() && it != "<none>" },
      ip = ip?.contentOrNull?.takeIf { it.isNotEmpty() && it != "<none>" },
      status = status?.contentOrNull.orEmpty(),
      ready = counts.getOrNull(0)?.toIntOrNull() ?: 0,
      containers = counts.getOrNull(1)?.toIntOrNull() ?: 0,
      // Recent servers print "3 (2m ago)" where older ones print 3.
      restarts = restarts?.let { it.intOrNull ?: it.contentOrNull?.substringBefore(' ')?.toIntOrNull() } ?: 0,
      lastRestart = restarts?.contentOrNull?.let(::restartAge),
      meta = meta,
      // "1/2" for one of two that is met, "<none>" for a pod without any.
      gateClosed = gates?.contentOrNull?.split('/')?.let { it.size == 2 && it[0] != it[1] } == true,
    )
  }

  @Serializable private class Table(val columnDefinitions: List<Column> = emptyList(), val rows: List<Row> = emptyList())

  @Serializable private class Column(val name: String? = null)

  @Serializable private class Row(val cells: List<JsonElement> = emptyList(), @SerialName("object") val source: RowObject? = null)

  @Serializable private class RowObject(val metadata: PodMeta = PodMeta())
}

/** A [java.time.Duration] kept as its milliseconds, as a pod line held on disk keeps how long ago a container restarted. */
object DurationMillis : KSerializer<java.time.Duration> {
  override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("DurationMillis", PrimitiveKind.LONG)

  override fun serialize(encoder: Encoder, value: java.time.Duration) = encoder.encodeLong(value.toMillis())

  override fun deserialize(decoder: Decoder): java.time.Duration = java.time.Duration.ofMillis(decoder.decodeLong())
}
