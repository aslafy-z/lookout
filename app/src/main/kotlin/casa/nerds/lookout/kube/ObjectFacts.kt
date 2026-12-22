package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A status condition as most kinds report them, [since] its last change when the cluster says it. [neutral] marks one that is not
 * healthy and needs no look: a pod that succeeded is no longer ready, by design. [problem] says that its object names this
 * condition after a problem, whatever its type looks like.
 */
data class Condition(val type: String, val status: String, val reason: String?, val message: String?, val neutral: Boolean = false, val since: Instant? = null, val problem: Boolean = false) {
  /** Good when True for most (Ready, Available), good when False for those named after a problem. */
  val healthy: Boolean
    get() = if (trouble) status != "True" else status == "True"

  /** Named after a problem: True says something is wrong. */
  val trouble: Boolean
    get() = problem || TROUBLE.containsMatchIn(type)

  private companion object {
    // Node problem detector, Talos and kubelet name problems this way: MemoryPressure, KernelDeadlock...
    // So does the VPA recommender: NoPodsMatched, ConfigUnsupported, LowConfidence.
    val TROUBLE = Regex("Problem|Unhealthy|Pressure|Deadlock|Unavailable|Fail|Readonly|Degraded|Stalled|Error|NoPodsMatched|Unsupported|LowConfidence")
  }
}

/** One address of a Service's EndpointSlices, and the pod behind it when there is one. */
data class Endpoint(val address: String, val ready: Boolean, val pod: String?)

/**
 * What the overview of any object shows, read from its JSON: when it was made, its owners, its
 * status conditions, labels and annotations; and for a Service its type, addresses and ports.
 */
object ObjectFacts {

  /**
   * Rows shown for every kind: age and owners, plus `status.phase` when the kind has one and
   * the page does not tell it elsewhere: as its [headline], as written or in words of its own
   * ([phaseTold]), or with [containerRows], a pod's rows that tell the state of each container.
   * An owner in [linked] (`Kind/name`) has its chip on the page and no row.
   */
  fun general(obj: JsonObject, now: Instant = Instant.now(), headline: Txt? = null, containerRows: Boolean = false, phaseTold: Boolean = false, linked: Set<String> = emptySet()): List<Pair<Txt, Txt>> = buildList {
    obj.at("metadata", "creationTimestamp")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { add(row(R.string.label_created, ago(it, now) + " · $it")) }
    obj.at("status", "phase")?.text()?.takeUnless { containerRows || phaseTold || raw(it) == headline }?.let { add(row(R.string.label_phase, it)) }
    (obj.at("metadata", "ownerReferences") as? JsonArray).orEmpty().forEach { o ->
      val ref = o as? JsonObject ?: return@forEach
      val owner = "${ref.at("kind")?.text()}/${ref.at("name")?.text()}"
      if (owner !in linked) add(row(R.string.label_owner, owner))
    }
  }

  /** An object's owner as its ownerReference names it, [group] null for a kind of the core API. */
  data class Owner(val kind: String, val group: String?, val name: String)

  /** The owner that manages [obj], the one its ownerReferences mark as its controller; null when none is. */
  fun controller(obj: JsonObject): Owner? {
    val ref = (obj.at("metadata", "ownerReferences") as? JsonArray).orEmpty().firstOrNull { (it as? JsonObject)?.at("controller")?.text() == "true" } as? JsonObject ?: return null
    return Owner(ref.at("kind")?.text() ?: return null, ref.at("apiVersion")?.text()?.takeIf { '/' in it }?.substringBefore('/'), ref.at("name")?.text() ?: return null)
  }

  /**
   * An object other than a pod being deleted since [deletionTimestamp] (no grace period: it is
   * the time of the request), and the [finalizers] that hold it, which whoever set them must
   * clear.
   */
  fun deleting(deletionTimestamp: String, finalizers: List<String>, now: Instant): Txt {
    val length = runCatching { Instant.parse(deletionTimestamp) }.getOrNull()?.let { age(java.time.Duration.between(it, now)) } ?: deletionTimestamp
    return if (finalizers.isEmpty()) txt(R.string.object_deleting, length) else plural(R.plurals.object_deleting_held, finalizers.size, length, finalizers.joinToString())
  }

  fun conditions(obj: JsonObject): List<Condition> {
    val succeeded = obj.at("kind")?.text() == "Pod" && obj.at("status", "phase")?.text() == "Succeeded"
    val node = obj.at("kind")?.text() == "Node" && obj.at("apiVersion")?.text() == "v1"
    return (obj.at("status", "conditions") as? JsonArray).orEmpty().mapNotNull { c ->
      val o = c as? JsonObject ?: return@mapNotNull null
      val type = o.at("type")?.text() ?: return@mapNotNull null
      val condition = Condition(type, o.at("status")?.text().orEmpty(), o.at("reason")?.text()?.ifEmpty { null }, o.at("message")?.text()?.ifEmpty { null }, since = o.at("lastTransitionTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }, problem = node && !nodeWorks(type))
      if (succeeded && !condition.healthy) condition.copy(neutral = true) else condition
    }
  }

  /**
   * Whether a condition of a Node says that something of it works. The kubelet and the node problem
   * detector name all the others after a problem (FrequentKubeletRestart, VMEventScheduled), with no word
   * in common; the monitoring agent of EKS ends its own with Ready, and k3s tells the voters of etcd.
   */
  private fun nodeWorks(type: String): Boolean = type.endsWith("Ready") || type == "EtcdIsVoter"

  fun labels(obj: JsonObject): Map<String, String> = strings(obj.at("metadata", "labels"))

  /** Annotations a person reads; the last-applied copy of the object and other blobs stay in the YAML. */
  fun annotations(obj: JsonObject): Map<String, String> =
    strings(obj.at("metadata", "annotations")).filterKeys { it != "kubectl.kubernetes.io/last-applied-configuration" }.filterValues { it.length <= 300 }

  /** A Service: type, cluster IP, outside addresses, ports and selector. */
  fun service(obj: JsonObject): List<Pair<Txt, Txt>> = buildList {
    val spec = obj.at("spec") as? JsonObject ?: return@buildList
    add(row(R.string.label_type, spec.at("type")?.text() ?: "ClusterIP"))
    spec.at("clusterIP")?.text()?.let { add(row(R.string.label_cluster_ip, if (it == "None") txt(R.string.fact_headless) else raw(it))) }
    val outside =
      (obj.at("status", "loadBalancer", "ingress") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { i -> i.at("ip")?.text() ?: i.at("hostname")?.text() } } +
        (spec.at("externalIPs") as? JsonArray).orEmpty().mapNotNull { it.text() }
    outside.forEach { add(row(R.string.label_external, it)) }
    spec.at("externalName")?.text()?.let { add(row(R.string.label_external_name, it)) }
    (spec.at("ports") as? JsonArray).orEmpty().forEach { p ->
      val o = p as? JsonObject ?: return@forEach
      val port = o.at("port")?.text().orEmpty()
      val target = o.at("targetPort")?.text()?.takeIf { it != port }?.let { " → $it" }.orEmpty()
      val on = raw("$port$target/${o.at("protocol")?.text() ?: "TCP"}")
      val label = o.at("name")?.text()?.let { txt(R.string.label_port_named, it) } ?: txt(R.string.label_port)
      add(label to (o.at("nodePort")?.text()?.let { on + " · " + txt(R.string.fact_node_port, it) } ?: on))
    }
    strings(spec.at("selector")).takeIf { it.isNotEmpty() }?.let { add(row(R.string.label_selector, it.entries.joinToString(", ") { (k, v) -> "$k=$v" })) }
    spec.at("sessionAffinity")?.text()?.takeIf { it != "None" }?.let { add(row(R.string.label_session_affinity, it)) }
  }

  /**
   * For each address a LoadBalancer Service was given, as its row shows it, what a browser opens:
   * the address on the Service's first port, when that port is TCP.
   */
  fun serviceUrls(obj: JsonObject): Map<Txt, String> {
    if (obj.at("spec", "type")?.text() != "LoadBalancer") return emptyMap()
    val first = (obj.at("spec", "ports") as? JsonArray)?.firstOrNull()
    if (first != null && (first.jsonAt("protocol") ?: "TCP") != "TCP") return emptyMap()
    val port = first?.jsonAt("port")?.toIntOrNull()
    return (obj.at("status", "loadBalancer", "ingress") as? JsonArray).orEmpty()
      .mapNotNull { i -> (i.jsonAt("ip") ?: i.jsonAt("hostname"))?.let { address -> HostUrl.loadBalancer(address, port)?.let { raw(address) to it } } }
      .toMap()
  }

  /** The addresses of a Service from its EndpointSlices list. */
  fun endpoints(slices: JsonObject): List<Endpoint> =
    (slices.at("items") as? JsonArray).orEmpty().flatMap { s ->
      ((s as? JsonObject)?.at("endpoints") as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val address = (o.at("addresses") as? JsonArray)?.firstOrNull()?.text() ?: return@mapNotNull null
        // A missing ready condition means ready, as the API defines it.
        val ready = o.at("conditions", "ready")?.text() != "false"
        val pod = o.at("targetRef")?.takeIf { it.jsonAt("kind") == "Pod" }?.jsonAt("name")
        Endpoint(address, ready, pod)
      }
    }.distinctBy { it.address }

  /**
   * What a Service comes to: how many of its [endpoints] are ready, the name an ExternalName one
   * points to, which has no endpoint of its own, or its type while its endpoints are not known.
   */
  fun serviceHeadline(obj: JsonObject, endpoints: List<Endpoint>?): Txt {
    val type = obj.at("spec", "type")?.text() ?: "ClusterIP"
    return when {
      type == EXTERNAL_NAME -> raw(obj.at("spec", "externalName")?.text() ?: type)
      endpoints == null -> raw(type)
      endpoints.isEmpty() -> txt(R.string.object_no_endpoint)
      else -> txt(R.string.object_endpoints_ready, endpoints.count { it.ready }, endpoints.size)
    }
  }

  const val EXTERNAL_NAME = "ExternalName"

  /** How long ago [then] was: "3 d ago". */
  fun ago(then: Instant, now: Instant): Txt = txt(R.string.time_ago, age(Duration.between(then, now)))

  /** A length of time in its largest unit, written the same in every language: "3 d", "5 h", "12 min", "40 s". */
  fun age(d: Duration): String =
    when {
      d.toDays() >= 1 -> "${d.toDays()} d"
      d.toHours() >= 1 -> "${d.toHours()} h"
      d.toMinutes() >= 1 -> "${d.toMinutes()} min"
      else -> "${d.seconds.coerceAtLeast(0)} s"
    }

  private fun strings(e: JsonElement?): Map<String, String> = (e as? JsonObject)?.mapValues { it.value.text().orEmpty() }.orEmpty()

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.jsonAt(key: String): String? = (this as? JsonObject)?.get(key)?.text()

  private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
}
