package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.WatchEvent
import casa.nerds.lookout.text.Words
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A workload as a watch last told it: [obj], null once it is deleted, and for a Deployment the
 * ReplicaSets of its namespace by name.
 */
data class WorkloadLive(val obj: JsonObject?, val replicaSets: Map<String, JsonObject> = emptyMap()) {

  /** This after [events], in the order they came. An error the API server sent in a watch ends it. */
  fun fold(events: List<WorkloadEvent>): WorkloadLive {
    var obj = obj
    val sets = replicaSets.toMutableMap()
    for (event in events) {
      when (val e = event.event) {
        is WatchEvent.Added -> if (event.replicaSet) name(e.obj)?.let { sets[it] = e.obj } else obj = e.obj
        is WatchEvent.Modified -> if (event.replicaSet) name(e.obj)?.let { sets[it] = e.obj } else obj = e.obj
        is WatchEvent.Deleted -> if (event.replicaSet) name(e.obj)?.let { sets.remove(it) } else obj = null
        is WatchEvent.Error -> throw KubeApiException(e.code, Words.say(e.message))
        is WatchEvent.Bookmark, is WatchEvent.Skipped -> Unit
      }
    }
    return WorkloadLive(obj, sets)
  }

  private fun name(obj: JsonObject): String? = ((obj["metadata"] as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull
}

/** One event of the watch of a workload, or of the ReplicaSets around it when [replicaSet]. */
data class WorkloadEvent(val event: WatchEvent<JsonObject>, val replicaSet: Boolean = false)

/**
 * The workload [name] of [type] as it changes, with the ReplicaSets of its namespace for a
 * Deployment: both read once through [read], then watched from there, the events gathered for
 * [batch] ms. The flow ends when the API server closes a watch, and fails as the watch does;
 * whoever collects it starts it again.
 */
fun watchWorkload(kube: suspend () -> KubeClient, read: suspend (suspend (KubeClient) -> WorkloadStart) -> WorkloadStart, type: ResourceType, namespace: String, name: String, batch: Long): Flow<WorkloadLive> = flow {
  val own = KubeClient.collection(prefix(type), type.plural, namespace) + "?fieldSelector=metadata.name%3D" + java.net.URLEncoder.encode(name, "UTF-8")
  val sets = ResourceTypes.forKind("ReplicaSet")!!.takeIf { type.kind == "Deployment" }?.let { KubeClient.collection(prefix(it), it.plural, namespace) }
  val start =
    read { client ->
      val listed = client.raw(own)
      val setList = sets?.let { client.raw(it) }
      WorkloadStart(WorkloadLive(items(listed).firstOrNull(), items(setList).mapNotNull { rs -> rs.name()?.let { it to rs } }.toMap()), listed.version(), setList?.version())
    }
  var state = start.live
  emit(state)
  if (state.obj == null) return@flow
  val client = kube()
  val streams =
    listOfNotNull(
      client.watch(own, start.version, JsonObject.serializer()).map { WorkloadEvent(it) },
      sets?.let { path -> client.watch(path, start.setsVersion, JsonObject.serializer()).map { WorkloadEvent(it, replicaSet = true) } },
    )
  try {
    // A watch the server closed ends the other too: both start again from a new read.
    emitAll(streams.map { s -> s.onCompletion { e -> if (e == null) throw WatchClosed() } }.merge().batched(batch).map { events -> state.fold(events).also { state = it } })
  } catch (e: WatchClosed) {
    return@flow
  }
}

/** What a watch of a workload starts from: what was read, and the versions the lists were read at. */
class WorkloadStart(val live: WorkloadLive, val version: String?, val setsVersion: String?)

/** A watch ended as the API server ends them, without a failure. */
private class WatchClosed : Exception()

private fun prefix(type: ResourceType) = if (type.group.isEmpty()) "/api/${type.version}" else "/apis/${type.group}/${type.version}"

private fun items(list: JsonObject?): List<JsonObject> = (list?.get("items") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

private fun JsonObject.name(): String? = ((this["metadata"] as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull

private fun JsonObject.version(): String? = ((this["metadata"] as? JsonObject)?.get("resourceVersion") as? JsonPrimitive)?.contentOrNull
