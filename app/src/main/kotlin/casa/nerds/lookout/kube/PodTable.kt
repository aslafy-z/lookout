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
data class PodSummary(val namespace: String, val name: String, val node: String?, val status: String, val ready: Int, val containers: Int, val restarts: Int) {
  val state: PodState
    get() {
      val reason = status.removePrefix("Init:")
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

  private companion object {
    val PENDING = setOf("Pending", "ContainerCreating", "PodInitializing", "Terminating")
  }
}

object PodTable {
  private val json = Json { ignoreUnknownKeys = true }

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
        status = cell(cells, "Status")?.contentOrNull.orEmpty(),
        ready = ready.getOrNull(0)?.toIntOrNull() ?: 0,
        containers = ready.getOrNull(1)?.toIntOrNull() ?: 0,
        // Recent servers print "3 (2m ago)" where older ones print 3.
        restarts = cell(cells, "Restarts")?.let { it.intOrNull ?: it.contentOrNull?.substringBefore(' ')?.toIntOrNull() } ?: 0,
      )
    }
  }
}
