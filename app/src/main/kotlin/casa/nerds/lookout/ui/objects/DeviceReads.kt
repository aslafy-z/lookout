package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.DeviceGroup
import casa.nerds.lookout.kube.Dra
import casa.nerds.lookout.kube.TemplateRefs
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.builtIn
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a page reads of the devices given through claims (Dynamic Resource Allocation): the claims
 * of a pod or a workload that names one, with what the node of the pod offers, or the devices of
 * a node with the claims that hold them. Nothing is asked for any other page.
 */
internal class DeviceReads private constructor(private val key: ObjectKey, private val obj: JsonObject, private val podSpec: JsonElement?, private val claims: List<JsonObject>?, private val slices: List<JsonObject>) {

  /** The devices of the page, [pods] being those of a workload. */
  fun groups(pods: Set<String>): List<DeviceGroup> =
    when {
      key.builtIn == "Node" -> Dra.node(slices, claims)
      podSpec == null -> emptyList()
      key.builtIn == "Pod" -> Dra.pod(obj, claims, slices)
      else -> Dra.workload(podSpec, pods, claims)
    }

  companion object {
    private val WORKLOADS = setOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /** Reads for the page of [obj], which is [key], with [list]: the items at a path of a kind at the version served, null when they could not be read. */
    suspend fun read(key: ObjectKey, obj: JsonObject, list: suspend (group: String, kind: String, path: (version: String) -> String) -> List<JsonObject>?): DeviceReads = coroutineScope {
      val podSpec = if (key.builtIn in WORKLOADS) TemplateRefs.podSpec(obj, key.kind)?.takeIf(Dra::claimsAny) else null
      val node = if (key.builtIn == "Node") key.name else ((podSpec?.get("nodeName")) as? JsonPrimitive)?.contentOrNull?.takeIf { key.builtIn == "Pod" }
      val slices = async { node?.let { n -> list(Dra.GROUP, Dra.SLICE) { Dra.slicesPath(it, n) } }.orEmpty() }
      // The claims of the cluster tell who holds the devices of a node: asked for only when it offers some.
      val claims =
        when {
          podSpec != null -> list(Dra.GROUP, Dra.CLAIM) { Dra.claimsPath(it, key.namespace) }
          key.builtIn == "Node" && slices.await().isNotEmpty() -> list(Dra.GROUP, Dra.CLAIM) { Dra.claimsPath(it, null) }
          else -> null
        }
      DeviceReads(key, obj, podSpec, claims, slices.await())
    }
  }
}
