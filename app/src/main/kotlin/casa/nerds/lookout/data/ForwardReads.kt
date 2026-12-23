package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ForwardPorts
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ResourceTypes
import java.net.URLEncoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Where the port-forwards that follow a Service or a workload lead as its pods come and go. */
object ForwardReads {
  /** The workloads whose pods take each other's place. */
  val FOLLOWED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet")

  /**
   * [target] with the pod its Service or its workload leads to now, the first ready one by name
   * as when the forward started, and the port there; of a workload, only a pod it owns, as the
   * labels of another can match its selector. Null when no pod is ready, or when the
   * Service has lost the port.
   */
  suspend fun again(kube: KubeClient, target: ForwardTarget): ForwardTarget? {
    val base = "/api/v1/namespaces/${target.namespace}"
    suspend fun pods(selector: String): List<JsonObject> = (kube.raw("$base/pods?labelSelector=" + URLEncoder.encode(selector, "UTF-8"))["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    if (target.service != null) {
      val service = kube.raw("$base/services/${target.service}")
      val selector = ForwardPorts.selector(service) ?: return null
      return ForwardPorts.ofService(service, pods(selector)).firstOrNull { it.servicePort == target.servicePort }?.let { target.copy(pod = it.pod, port = it.port) }
    }
    val workload = target.workload?.takeIf { it.kind in FOLLOWED } ?: return null
    val type = ResourceTypes.forKind(workload.kind) ?: return null
    val selector = LabelSelectors.query((kube.raw(type.path(target.namespace, workload.name))["spec"] as? JsonObject)?.get("selector")) ?: return null
    val own = pods(selector).filter { KubeClient.json.decodeFromJsonElement(KubePod.serializer(), it).belongsTo(workload) }
    val pod = ForwardPorts.firstReady(own) ?: return null
    return (pod["metadata"] as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { target.copy(pod = it) }
  }
}
