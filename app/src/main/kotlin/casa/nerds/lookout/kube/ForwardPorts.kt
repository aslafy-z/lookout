package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A port that can be forwarded: [port] of [pod], with the [name] the pod or the Service gives
 * it. [servicePort] is the port of the Service it was reached through. [scheme] is `http` or
 * `https` when the port looks like one a browser opens.
 */
data class ForwardPort(val pod: String, val port: Int, val name: String? = null, val servicePort: Int? = null, val scheme: String? = null)

/** The ports a pod or a Service offers to a forward, read from their objects. */
object ForwardPorts {

  /** The TCP ports the containers of [pod] declare, in their order, each once. */
  fun ofPod(pod: JsonObject): List<ForwardPort> {
    val name = pod.text("metadata", "name").orEmpty()
    return containerPorts(pod).map { ForwardPort(name, it.first, it.second, scheme = scheme(it.second, it.first)) }.distinctBy { it.port }
  }

  /**
   * The TCP ports of [service], each led to its target port in the first ready pod of [pods],
   * the pods its selector matches, as `kubectl port-forward svc/…` does. A target port given by
   * name is looked up in that pod. Empty when no pod is ready or no port resolves.
   */
  fun ofService(service: JsonObject, pods: List<JsonObject>): List<ForwardPort> {
    val pod = firstReady(pods) ?: return emptyList()
    val podName = pod.text("metadata", "name").orEmpty()
    val declared = containerPorts(pod)
    return (service.at("spec", "ports") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { port ->
      if ((port.text("protocol") ?: "TCP") != "TCP") return@mapNotNull null
      val servicePort = (port["port"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
      val target = port["targetPort"] as? JsonPrimitive
      val number = target?.intOrNull ?: target?.contentOrNull?.let { named -> declared.firstOrNull { it.second == named }?.first } ?: if (target == null) servicePort else return@mapNotNull null
      val name = port.text("name")
      ForwardPort(podName, number, name, servicePort, scheme(name, servicePort, port.text("appProtocol")) ?: scheme(null, number))
    }
  }

  /**
   * Why no forward can go through [service] whatever its pods do, null when one can: it needs a
   * selector to find a pod, as `kubectl port-forward svc/…` does, and a TCP port.
   */
  fun serviceBlock(service: JsonObject): Txt? =
    when {
      selector(service) == null -> txt(R.string.forward_service_no_selector)
      (service.at("spec", "ports") as? JsonArray).orEmpty().none { ((it as? JsonObject)?.text("protocol") ?: "TCP") == "TCP" } -> txt(R.string.forward_service_no_port)
      else -> null
    }

  /** The label selector of [service] as a query value, or null when it selects no pods (an ExternalName, endpoints kept by hand). */
  fun selector(service: JsonObject): String? = Services.selector(service).takeIf { it.isNotEmpty() }?.entries?.joinToString(",") { (key, value) -> "$key=$value" }

  /** The pod a forward asked through a Service goes to: of [pods], the first by name that is ready. */
  fun firstReady(pods: List<JsonObject>): JsonObject? = pods.filter { ready(it) }.minByOrNull { it.text("metadata", "name").orEmpty() }

  /**
   * The pod a forward asked on a workload goes to: of its [pods], the first by name that is ready, else the first that
   * runs, as `kubectl port-forward` does. An app that never turns ready is one whose port is worth a look.
   */
  fun taken(pods: List<KubePod>): KubePod? {
    val up = pods.filter { it.status.phase == "Running" && it.metadata.deletionTimestamp == null }.sortedBy { it.metadata.name }
    return up.firstOrNull { ready(it) } ?: up.firstOrNull { it.runningContainers.isNotEmpty() }
  }

  /** Whether [pod] runs, is ready and was not asked to go. */
  fun ready(pod: KubePod): Boolean = pod.status.phase == "Running" && pod.metadata.deletionTimestamp == null && pod.status.conditions.any { it.type == "Ready" && it.status == "True" }

  /** Whether [pod] runs, is ready and was not asked to go. */
  fun ready(pod: JsonObject): Boolean =
    pod.text("status", "phase") == "Running" &&
      pod.at("metadata", "deletionTimestamp") == null &&
      (pod.at("status", "conditions") as? JsonArray).orEmpty().any { (it as? JsonObject)?.text("type") == "Ready" && it.text("status") == "True" }

  /**
   * `http` or `https` when a port named [name], numbered [port] and declared as [appProtocol]
   * looks like one a browser opens, null otherwise. A guess: the person can set it.
   */
  fun scheme(name: String?, port: Int, appProtocol: String? = null): String? {
    val words = listOfNotNull(name, appProtocol).joinToString(" ").lowercase()
    return when {
      "https" in words || port in HTTPS_PORTS -> "https"
      "http" in words || "web" in words || port in HTTP_PORTS -> "http"
      else -> null
    }
  }

  /**
   * `http` or `https` for the [port] of a Service a browser may open, null for one of another
   * protocol, by its name, what it declares or its number. A port that says nothing of its protocol may be a page.
   */
  fun opened(port: JsonElement?): String? {
    val name = port.text("name")
    val says = port.text("appProtocol")
    val number = port.text("port")?.toIntOrNull() ?: return HTTP
    val words = "$name $says".lowercase()
    if (OTHER_NAMES.containsMatchIn(words) && "http" !in words && "web" !in words) return null
    return scheme(name, number, says) ?: HTTP.takeIf { number !in OTHER_PORTS }
  }

  /** The TCP ports declared by the containers of [pod], sidecars included, with their names. */
  private fun containerPorts(pod: JsonObject): List<Pair<Int, String?>> =
    listOf("containers", "initContainers").flatMap { (pod.at("spec", it) as? JsonArray).orEmpty() }.flatMap { ((it as? JsonObject)?.get("ports") as? JsonArray).orEmpty() }.mapNotNull { it as? JsonObject }.mapNotNull { port ->
      if ((port.text("protocol") ?: "TCP") != "TCP") return@mapNotNull null
      (port["containerPort"] as? JsonPrimitive)?.intOrNull?.let { it to port.text("name") }
    }

  private val HTTP_PORTS = setOf(80, 3000, 5000, 8000, 8080, 8081, 8888, 9000, 9090, 9093)
  private val HTTPS_PORTS = setOf(443, 8443, 9443)
  private const val HTTP = "http"

  /** What a port of another protocol is named after, or declares. */
  private val OTHER_NAMES = Regex("postgres|pgsql|mysql|maria|mongo|redis|memcache|amqp|mqtt|kafka|nats|grpc|h2c|ssh|ftp|dns|smtp|imap|ldap|tcp")

  /** What no browser opens: files, shells, mail, names, directories, databases and queues. */
  private val OTHER_PORTS = setOf(21, 22, 25, 53, 389, 465, 587, 636, 993, 1433, 1883, 2379, 3306, 4222, 5432, 5672, 6379, 8883, 9042, 9092, 11211, 27017)
}
