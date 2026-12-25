package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What answers behind a Service, from the object, its EndpointSlices list and the pods it picks. */
object Services {
  const val EXTERNAL_NAME = "ExternalName"

  /**
   * The state of [service]: how many of its endpoints are ready, the name an ExternalName one
   * points to, which has no endpoint of its own, or its type while its [slices] are not known.
   * One that picks pods and has no ready endpoint, or a port none of them serves, says why, by
   * the [pods] its selector picks when they were read. A Service without a selector says no more
   * than its count: what writes its endpoints knows why.
   */
  fun state(service: JsonObject, slices: JsonObject?, pods: List<KubePod>?): ObjectState {
    val type = service.at("spec", "type")?.text() ?: "ClusterIP"
    if (type == EXTERNAL_NAME) return ObjectState(raw(service.at("spec", "externalName")?.text() ?: type), null, null)
    if (slices == null) return ObjectState(raw(type), null, null)
    val endpoints = ObjectFacts.endpoints(slices, needPort = declaresPorts(service))
    val ready = endpoints.count { it.ready }
    val headline = if (endpoints.isEmpty()) txt(R.string.object_no_endpoint) else txt(R.string.object_endpoints_ready, ready, endpoints.size)
    val selector = selector(service).ifEmpty { return ObjectState(headline, null, null) }
    val problem: Txt? =
      unserved(service, slices)?.let { txt(R.string.object_service_no_port, it.target, it.port) }
        ?: when {
          ready > 0 -> null
          pods?.isEmpty() == true -> txt(R.string.object_service_no_pod, words(selector))
          else -> txt(R.string.object_service_no_ready_pod)
        }
    return ObjectState(headline, problem, if (problem == null) null else if (ready > 0) PageHealth.WARN else PageHealth.FAIL)
  }

  /** The labels the pods of [service] carry; empty when it picks none (an ExternalName, endpoints kept by hand). */
  fun selector(service: JsonObject): Map<String, String> =
    (service.at("spec", "selector") as? JsonObject).orEmpty().mapNotNull { (key, value) -> value.text()?.let { key to it } }.toMap()

  /** Whether [service] sends its traffic to a pod with [labels]. */
  fun picks(service: JsonObject, labels: Map<String, String>): Boolean = selector(service).let { wanted -> wanted.isNotEmpty() && wanted.all { (key, value) -> labels[key] == value } }

  /** The labels of the pods [obj] of [kind] makes, its own for a Pod; empty for a kind Kubernetes makes no pod for. */
  fun podLabels(obj: JsonObject, kind: String): Map<String, String> =
    when (kind) {
      "Pod" -> (obj.at("metadata", "labels") as? JsonObject).orEmpty().mapValues { (_, value) -> value.text().orEmpty() }
      in MAKERS -> TemplateRefs.podLabels(obj, kind)
      else -> emptyMap()
    }

  /** The kinds whose controller makes pods from a template. */
  private val MAKERS = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "ReplicationController", "Job", "CronJob")

  /** How many workloads [workloads] names at most: a selector that picks more is told by the pods. */
  private const val MOST = 5

  /** The workloads whose [pods] a Service picks, the one with the most pods first: two of them share its requests. */
  fun workloads(pods: List<KubePod>): List<WorkloadRef> =
    pods.map { it.workload }.filter { it.kind != "Pod" }.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<WorkloadRef, Int>> { it.value }.thenBy { it.key.name }).map { it.key }.take(MOST)

  /**
   * Whether the number [port] of [service] sends to is declared by none of [pods], those it picks,
   * though each of their containers declares some: most often the wrong number. A container may
   * open a port it does not declare, so this is no proof, and nothing is said of one that declares
   * none beside a proxy that does. A headless Service sends nothing to it.
   */
  fun undeclared(service: JsonObject, port: JsonElement, pods: List<KubePod>): Boolean {
    val number = (port.text("targetPort") ?: port.text("port"))?.toIntOrNull() ?: return false
    if (pods.isEmpty() || service.text("spec", "clusterIP") == "None") return false
    val protocol = port.text("protocol") ?: "TCP"
    return pods.all { pod ->
      val declared = (pod.spec.containers + pod.spec.initContainers).flatMap { it.ports }
      declared.isNotEmpty() && pod.spec.containers.all { it.ports.isNotEmpty() } && declared.none { it.containerPort == number && it.protocol == protocol }
    }
  }

  /** Whether traffic to [service] goes to ports: a headless one may declare none, and only names its pods. */
  fun declaresPorts(service: JsonObject): Boolean = service.list("spec", "ports").isNotEmpty()

  private fun words(selector: Map<String, String>): String = selector.entries.joinToString(", ") { (k, v) -> "$k=$v" }

  /** A [port] of a Service that goes to a container port by its name, [target]. */
  private data class NamedPort(val port: String, val target: String)

  /**
   * The first port of [service] that goes to a named port none of its ready pods has. The slices
   * then hold those pods as ready and leave the port out.
   */
  private fun unserved(service: JsonObject, slices: JsonObject): NamedPort? {
    val open = slices.list("items").filter { slice -> slice.list("endpoints").any { ObjectFacts.ready(it) } }.ifEmpty { return null }
    val served = open.flatMapTo(HashSet()) { slice -> slice.list("ports").map(::nameOf) }
    return service.list("spec", "ports").firstNotNullOfOrNull { port ->
      val target = port.at("targetPort")?.text()?.takeIf { it.toIntOrNull() == null } ?: return@firstNotNullOfOrNull null
      if (nameOf(port) in served) null else NamedPort(port.at("port")?.text().orEmpty(), target)
    }
  }

  /** The name a port has in a Service and in its slices, empty for one without: the only port may have none. */
  private fun nameOf(port: JsonElement): String = port.at("name")?.text().orEmpty()
}
