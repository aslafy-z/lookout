package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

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
    // Others say what they refuse: InvalidSpec, Denied, PoolConflict.
    val TROUBLE = Regex("Problem|Unhealthy|Pressure|Deadlock|Unavailable|Fail|Readonly|Degraded|Stalled|Error|NoPodsMatched|Unsupported|LowConfidence|NotReady|Conflict|Invalid|Incompatible|Denied")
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
    obj.at("metadata", "creationTimestamp")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { add(row(R.string.label_created, moment(it, now))) }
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
   * the time of the request), and what its [finalizers] wait for: the end of its use
   * ([InUse]) and whoever set the others, which must clear them.
   */
  fun deleting(deletionTimestamp: String, finalizers: List<String>, now: Instant): Txt {
    val length = runCatching { Instant.parse(deletionTimestamp) }.getOrNull()?.let { age(java.time.Duration.between(it, now)) } ?: deletionTimestamp
    val use = InUse.of(finalizers)
    val others = use?.beside(finalizers).orEmpty()
    val also = if (others.isEmpty()) null else txt(R.string.object_deleting_also, others.joinToString())
    return when (use) {
      InUse.CLAIM -> listOfNotNull(txt(R.string.object_deleting_mounted, length), also).joined(" · ")
      InUse.VOLUME -> listOfNotNull(txt(R.string.object_deleting_claimed, length), also).joined(" · ")
      null -> if (finalizers.isEmpty()) txt(R.string.object_deleting, length) else plural(R.plurals.object_deleting_held, finalizers.size, length, finalizers.joinToString())
    }
  }

  /** The conditions of [obj]; a command in a message is read as that of a container, and an address may stop at its host ([SaidAddresses.of]). */
  fun conditions(obj: JsonObject): List<Condition> {
    val kind = obj.at("kind")?.text()
    val succeeded = kind == "Pod" && obj.at("status", "phase")?.text() == "Succeeded"
    val node = kind == "Node" && obj.at("apiVersion")?.text() == "v1"
    return (obj.at("status", "conditions") as? JsonArray).orEmpty().mapNotNull { c ->
      val o = c as? JsonObject ?: return@mapNotNull null
      val type = o.at("type")?.text() ?: return@mapNotNull null
      val condition = Condition(type, o.at("status")?.text().orEmpty(), o.at("reason")?.text()?.ifEmpty { null }, o.at("message")?.text()?.ifEmpty { null }?.let { SaidAddresses.of(kind, it) }, since = o.at("lastTransitionTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }, problem = node && !nodeWorks(type))
      if (succeeded && !condition.healthy) condition.copy(neutral = true) else condition
    }
  }

  /** The status that says something is wrong of a Node whose condition is of this [type]. */
  fun wrongOfNode(type: String): String = if (nodeWorks(type)) "False" else "True"

  /** [c], a condition of a Node, as [conditions] reads those of any object. */
  fun ofNode(c: NodeCondition): Condition =
    Condition(c.type, c.status, c.reason?.ifEmpty { null }, c.message?.ifEmpty { null }?.let { SaidAddresses.of("Node", it) }, since = instant(c.lastTransitionTime), problem = !nodeWorks(c.type))

  /**
   * Whether a condition of a Node says that something of it works. The kubelet and the node problem
   * detector name all the others after a problem (FrequentKubeletRestart, VMEventScheduled), with no word
   * in common; the monitoring agent of EKS ends its own with Ready, and k3s tells the voters of etcd.
   * Anyone may write one more, "GPUHealthy" say, and its name tells which way it goes.
   */
  private fun nodeWorks(type: String): Boolean = type == "EtcdIsVoter" || WORKS.any { type.endsWith(it) }

  /** With their capital: "Unhealthy" and "Unavailable" say the reverse. */
  private val WORKS = listOf("Ready", "Healthy", "Available", "Succeeded", "Configured")

  fun labels(obj: JsonObject): Map<String, String> = strings(obj.at("metadata", "labels"))

  /** Those of [labels] a page shows: what a Job writes on its pods under two names is shown under the current one. */
  fun shownLabels(labels: Map<String, String>): Map<String, String> = labels.filterNot { (key, value) -> key in OF_JOB && labels["batch.kubernetes.io/$key"] == value }

  private val OF_JOB = setOf("controller-uid", "job-name")

  /** Annotations a person reads; the last-applied copy of the object and other blobs stay in the YAML, and the page has a row for its revision. */
  fun annotations(obj: JsonObject): Map<String, String> =
    strings(obj.at("metadata", "annotations")).filterKeys { it !in NOT_SHOWN }.filterValues { it.length <= READABLE }

  private val NOT_SHOWN = setOf("kubectl.kubernetes.io/last-applied-configuration", "deployment.kubernetes.io/revision")

  /** The longest annotation a page shows. */
  const val READABLE = 300

  /** The traffic policy of a Service that keeps requests to the machine they come to: one without a pod of it drops them. */
  private const val LOCAL = "Local"

  /** The one that sends them to any pod of the Service. */
  private const val CLUSTER = "Cluster"

  /** A Service: type, cluster IP, outside addresses, those on its [machines] ([NodePorts]), ports, by what the [pods] it picks declare, selector, and what of its pods its traffic is kept to. */
  fun service(obj: JsonObject, pods: List<KubePod> = emptyList(), machines: Set<Txt> = emptySet()): List<Pair<Txt, Txt>> = buildList {
    val spec = obj.at("spec") as? JsonObject ?: return@buildList
    add(row(R.string.label_type, spec.at("type")?.text() ?: "ClusterIP"))
    // One of each IP version when it has both; the first is the one its name answers with first.
    val inside = spec.list("clusterIPs").mapNotNull { it.text() }.ifEmpty { listOfNotNull(spec.text("clusterIP")) }
    if (inside.isNotEmpty()) add(row(R.string.label_cluster_ip, if ("None" in inside) txt(R.string.fact_headless) else raw(inside.joinToString())))
    val outside =
      (obj.at("status", "loadBalancer", "ingress") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { i -> i.at("ip")?.text() ?: i.at("hostname")?.text() } } +
        (spec.at("externalIPs") as? JsonArray).orEmpty().mapNotNull { it.text() }
    outside.forEach { add(row(R.string.label_external, it)) }
    if (outside.isEmpty() && LoadBalancers.lacks(obj)) add(row(R.string.label_external, txt(R.string.fact_no_address_yet)))
    // Who may reach it from outside, unless the ranges let in every address of each family they name.
    if (spec.at("type")?.text() == "LoadBalancer")
      spec.list("loadBalancerSourceRanges").mapNotNull { it.text() }.takeIf { it.groupBy { r -> ':' in r }.values.any { family -> family.none { r -> r.endsWith("/0") } } }?.let { add(row(R.string.label_only_from, it.joinToString())) }
    machines.forEach { add(row(R.string.label_through_machine, it)) }
    spec.at("externalName")?.text()?.let { add(row(R.string.label_external_name, it)) }
    (spec.at("ports") as? JsonArray).orEmpty().forEach { p ->
      val o = p as? JsonObject ?: return@forEach
      val port = o.at("port")?.text().orEmpty()
      val target = o.at("targetPort")?.text()?.takeIf { it != port }?.let { " → $it" }.orEmpty()
      val on = raw("$port$target/${o.at("protocol")?.text() ?: "TCP"}")
      val label = o.at("name")?.text()?.let { txt(R.string.label_port_named, it) } ?: txt(R.string.label_port)
      val node = o.at("nodePort")?.text()?.let { txt(R.string.fact_node_port, it) }
      val undeclared = if (Services.undeclared(obj, o, pods)) txt(R.string.fact_port_undeclared) else null
      add(label to listOfNotNull(on, node, undeclared).joined(" · "))
    }
    strings(spec.at("selector")).takeIf { it.isNotEmpty() }?.let { add(row(R.string.label_selector, it.entries.joinToString(", ") { (k, v) -> "$k=$v" })) }
    spec.at("sessionAffinity")?.text()?.takeIf { it != "None" }?.let { add(row(R.string.label_session_affinity, it)) }
    if (spec.at("externalTrafficPolicy")?.text() == LOCAL) add(row(R.string.label_traffic_outside, txt(R.string.fact_traffic_outside_local)))
    if (spec.at("internalTrafficPolicy")?.text() == LOCAL) add(row(R.string.label_traffic_inside, txt(R.string.fact_traffic_inside_local)))
    trafficFirst(spec)?.let { add(row(R.string.label_traffic, it)) }
    // Its endpoints then all count as ready, whatever their pods say.
    if (spec.at("publishNotReadyAddresses")?.text() == "true") add(row(R.string.label_not_ready_pods, txt(R.string.fact_not_ready_reached)))
  }

  /** The pods the traffic of a Service goes to first (`trafficDistribution`); null where it is kept to a machine, which goes before, or where Lookout does not know the word. */
  private fun trafficFirst(spec: JsonObject): Txt? {
    // Only a Service reached from outside has a policy for that traffic.
    val policies = listOf(spec.at("internalTrafficPolicy")?.text() ?: CLUSTER, spec.at("externalTrafficPolicy")?.text())
    if (CLUSTER !in policies) return null
    return when (spec.at("trafficDistribution")?.text()) {
      "PreferClose", "PreferSameZone" -> txt(R.string.fact_traffic_zone_first)
      "PreferSameNode" -> txt(R.string.fact_traffic_machine_first)
      else -> null
    }
  }

  /**
   * For each address a LoadBalancer Service was given, as its row shows it, what a browser opens:
   * the address on the Service's first port, when that port is TCP and may be a page ([ForwardPorts.opened]).
   */
  fun serviceUrls(obj: JsonObject): Map<Txt, String> {
    if (obj.at("spec", "type")?.text() != "LoadBalancer") return emptyMap()
    val first = (obj.at("spec", "ports") as? JsonArray)?.firstOrNull()
    if (first != null && (first.jsonAt("protocol") ?: "TCP") != "TCP") return emptyMap()
    val scheme = ForwardPorts.opened(first) ?: return emptyMap()
    val port = first?.jsonAt("port")?.toIntOrNull()
    return (obj.at("status", "loadBalancer", "ingress") as? JsonArray).orEmpty()
      .mapNotNull { i -> (i.jsonAt("ip") ?: i.jsonAt("hostname"))?.let { address -> HostUrl.of(address, https = scheme == "https", port = port)?.let { raw(address) to it } } }
      .toMap()
  }

  /** The addresses of a Service from its EndpointSlices list. With [needPort], those of a slice without a port are not ready: no traffic reaches them. */
  fun endpoints(slices: JsonObject, needPort: Boolean = false): List<Endpoint> =
    slices.list("items").flatMap { s ->
      val closed = needPort && s.list("ports").isEmpty()
      s.list("endpoints").mapNotNull { e ->
        val address = e.list("addresses").firstOrNull()?.text() ?: return@mapNotNull null
        val pod = e.at("targetRef")?.takeIf { it.jsonAt("kind") == "Pod" }?.jsonAt("name")
        Endpoint(address, ready(e) && !closed, pod)
      }
    }.distinctBy { it.address }

  /** Whether an [endpoint] of a slice is ready: a missing condition means it is, as the API defines it. */
  fun ready(endpoint: JsonElement): Boolean = endpoint.at("conditions", "ready")?.text() != "false"

  /** How long ago [then] was: "3 d ago". */
  fun ago(then: Instant, now: Instant): Txt = txt(R.string.time_ago, age(Duration.between(then, now)))

  /**
   * A moment as a page tells it: how long ago, or in how long, then the day and the hour on the
   * phone's clock, which is the clock of its logs and events. The YAML keeps it as the cluster writes it.
   */
  fun moment(at: Instant, now: Instant): Txt = listOf(if (at.isAfter(now)) txt(R.string.time_in, age(Duration.between(now, at))) else ago(at, now), clockOf(at, now)).joined(" · ")

  /** A length of time in its largest unit, written the same in every language: "3 d", "5 h", "12 min", "40 s". */
  fun age(d: Duration): String =
    when {
      d.toDays() >= 1 -> "${d.toDays()} d"
      d.toHours() >= 1 -> "${d.toHours()} h"
      d.toMinutes() >= 1 -> "${d.toMinutes()} min"
      else -> "${d.seconds.coerceAtLeast(0)} s"
    }

  private fun strings(e: JsonElement?): Map<String, String> = (e as? JsonObject)?.mapValues { it.value.text().orEmpty() }.orEmpty()

  private fun JsonElement.jsonAt(key: String): String? = (this as? JsonObject)?.get(key)?.text()
}
