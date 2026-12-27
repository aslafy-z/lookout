package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import kotlinx.serialization.json.JsonObject

/** How a Service that opens a port on every machine is reached from outside when no load balancer stands before it. */
object NodePorts {
  /**
   * For each TCP port [service] opens on the machines, a machine and that port (`192.168.0.11:30080`),
   * with what a browser opens, null for a port of another protocol ([ForwardPorts.opened]). The machine is a
   * ready one of [nodes], one that runs a ready pod of [pods] first, and only such a one when the
   * Service keeps a request to the machine it comes to.
   */
  fun urls(service: JsonObject, pods: List<KubePod>, nodes: List<KubeNode>): Map<Txt, String?> {
    if (service.text("spec", "type") != "NodePort" && !LoadBalancers.lacks(service)) return emptyMap()
    val running = pods.filter { p -> p.status.conditions.any { it.type == "Ready" && it.status == "True" } }.mapNotNullTo(HashSet()) { it.spec.nodeName }
    val near = service.text("spec", "externalTrafficPolicy") == "Local"
    val address =
      nodes
        .filter { it.isReady && it.address != null && (!near || it.metadata.name in running) }
        .minWithOrNull(compareBy({ it.metadata.name !in running }, { it.metadata.name }))
        ?.address ?: return emptyMap()
    return service.list("spec", "ports")
      .filter { (it.text("protocol") ?: "TCP") == "TCP" }
      .mapNotNull { p ->
        val scheme = ForwardPorts.opened(p)
        val url = p.text("nodePort")?.toIntOrNull()?.let { HostUrl.of(address, https = scheme == "https", port = it) } ?: return@mapNotNull null
        raw(url.substringAfter("://")) to url.takeIf { scheme != null }
      }
      .toMap()
  }
}
