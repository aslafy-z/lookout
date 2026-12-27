package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ForwardPorts
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ResourceTypes
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Where the port-forwards that follow a Service or a workload lead as its pods come and go. */
object ForwardReads {
  /** The workloads that have another pod in the place of one that goes. */
  val FOLLOWED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet")

  /**
   * [target] with the pod its Service leads to now, the first ready one by name as when the
   * forward started, and the port there, or the one that takes the place of its own in its
   * workload ([next]); of a workload, only a pod it owns, as the labels of another can match its
   * selector. Null when there is no such pod, or when the Service has lost the port.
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
    val own = pods(selector).map { KubeClient.json.decodeFromJsonElement(KubePod.serializer(), it) }.filter { it.belongsTo(workload) }
    return next(own, target, Instant.now())?.let { target.copy(pod = it.metadata.name) }
  }

  /**
   * Which of [own], the pods of the workload of [target], takes the place of the one the forward leads to. The members
   * of a StatefulSet are not one another, nor are the pods of a DaemonSet: the same name for the one, the same node for
   * the other. A ready pod first, else one that runs for [STARTING] and is not ready: an app may never be.
   */
  internal fun next(own: List<KubePod>, target: ForwardTarget, now: Instant): KubePod? {
    val alike =
      when (target.workload?.kind) {
        "StatefulSet" -> own.filter { it.metadata.name == target.pod }
        "DaemonSet" -> own.filter { target.node == null || it.spec.nodeName == target.node }
        else -> own
      }
    return ForwardPorts.taken(alike.filter { ForwardPorts.ready(it) || it.startedAt?.isBefore(now - STARTING) == true })
  }

  /** A pod this young may be ready soon. */
  private val STARTING = Duration.ofMinutes(1)
}
