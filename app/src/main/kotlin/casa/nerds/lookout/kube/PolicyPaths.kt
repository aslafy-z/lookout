package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** A port a pod answers on, as its containers declare it. */
data class PodPort(val number: Int, val protocol: String, val name: String? = null) {
  val shown: String
    get() = "$protocol $number" + name?.let { " ($it)" }.orEmpty()
}

/**
 * A pod at one end of a connection: what a selector sees of it ([pod], and the labels of its
 * namespace, null when they could not be read), its addresses, whether it is on the network of
 * its machine ([onHost]), and where it answers.
 */
data class PathEnd(val pod: PodInfo, val nsLabels: Map<String, String>?, val ips: List<String>, val onHost: Boolean, val ports: List<PodPort>) {
  companion object {
    fun of(raw: JsonObject, nsLabels: Map<String, String>?): PathEnd? {
      val containers = raw.list("spec", "containers") + raw.list("spec", "initContainers").filter { it.text("restartPolicy") == "Always" }
      val ports = containers.flatMap { it.list("ports") }.mapNotNull { p -> p.text("containerPort")?.toIntOrNull()?.let { PodPort(it, p.text("protocol") ?: "TCP", p.text("name")) } }
      val ips = raw.list("status", "podIPs").mapNotNull { it.text("ip") }.ifEmpty { listOfNotNull(raw.text("status", "podIP")) }
      return PathEnd(PodInfo.one(raw) ?: return null, nsLabels, ips, raw.text("spec", "hostNetwork") == "true", ports.distinctBy { it.number to it.protocol })
    }
  }
}

/** What the policies of one end make of a connection: [by] are those the answer comes from. */
data class Passage(val state: State, val by: List<Policy> = emptyList(), val someRequests: Boolean = false) {
  enum class State {
    /** No policy isolates the end that way. */
    OPEN,

    /** A rule lets it through; with [someRequests], some HTTP requests or DNS names only. */
    ALLOWED,

    /** Isolated, and no rule lets it through. */
    CLOSED,

    /** A rule denies it. */
    DENIED,

    /** It depends on what Lookout does not read of the policies. */
    UNTOLD,
  }

  val stops: Boolean
    get() = state == State.CLOSED || state == State.DENIED
}

/** What happens on [ports] of the other pod (none: whatever the port): on the way [out] of the one that connects, then [into] the other. */
data class PathOn(val ports: List<PodPort>, val out: Passage, val into: Passage) {
  /** Whether it goes through; null when that cannot be told. */
  val through: Boolean?
    get() = if (out.stops || into.stops) false else if (out.state == Passage.State.UNTOLD || into.state == Passage.State.UNTOLD) null else true
}

/**
 * Whether the network policies let one pod connect to another. Kubernetes and Cilium policies
 * add up: an end that one of them isolates takes what any of them allows, less what a Cilium
 * rule denies. Calico's have an order and tiers, which are not followed: an end one of them picks is
 * [Passage.State.UNTOLD], as is one picked by a policy Cilium refused, whose former version may still hold. Answers to a connection that was let through always come back.
 */
object PolicyPaths {
  /** How many ports named by rules are looked at for a pod that declares none. */
  private const val PORTS = 8

  /** What [policies] make of a connection of [from] to [to], for each port it declares; else for those the rules name. */
  fun between(from: PathEnd, to: PathEnd, policies: List<Policy>): List<PathOn> {
    val ports = to.ports.ifEmpty { ruled(from, to, policies) }
    return ports.ifEmpty { listOf(null) }
      .map { port ->
        val out = passage(from, to.ports, port, TrafficDirection.EGRESS, policies) { p, family -> peer(p, family, to) }
        port to (out to passage(to, to.ports, port, TrafficDirection.INGRESS, policies) { p, family -> peer(p, family, from) })
      }
      .groupBy({ it.second }, { it.first })
      .map { (ways, on) -> PathOn(on.filterNotNull(), ways.first, ways.second) }
  }

  /** What [policies] make of a connection of [from] to an address that is [outside] the cluster: only its own end has any. */
  fun toOutside(from: PathEnd, outside: Outside, policies: List<Policy>): PathOn {
    val port = PodPort(outside.port, "TCP")
    return PathOn(listOf(port), passage(from, emptyList(), port, TrafficDirection.EGRESS, policies) { p, _ -> peer(p, outside) }, Passage(Passage.State.OPEN))
  }

  private fun ruled(from: PathEnd, to: PathEnd, policies: List<Policy>): List<PodPort> =
    policies
      .flatMap { p -> p.specs.map { p to it } }
      .flatMap { (p, spec) ->
        spec.rules.filter { r -> picks(p, spec, if (r.direction == TrafficDirection.EGRESS) from else to) != false }.flatMap { it.ports }
      }
      .mapNotNull { p -> p.port?.toIntOrNull()?.let { PodPort(it, p.protocol ?: "TCP") } }
      .filter { it.number != DNS }
      .distinct()
      .sortedBy { it.number }
      .take(PORTS)

  /** What the policies that pick [held] make of the traffic of [direction] with the other end, which a peer names or not ([other]), on [port], among the [named] ones of the end that answers. */
  private fun passage(held: PathEnd, named: List<PodPort>, port: PodPort?, direction: TrafficDirection, policies: List<Policy>, other: (PolicyPeer, PolicyFamily) -> Boolean?): Passage {
    if (held.onHost) return Passage(if (policies.any { p -> p.specs.any { reaches(p, it, held, direction) } }) Passage.State.UNTOLD else Passage.State.OPEN)
    val isolating = LinkedHashSet<Policy>()
    val allowed = LinkedHashMap<Policy, Boolean>()
    val denied = LinkedHashSet<Policy>()
    val maybeIsolating = LinkedHashSet<Policy>()
    val maybeAllowed = LinkedHashSet<Policy>()
    val maybeDenied = LinkedHashSet<Policy>()
    val refused = LinkedHashSet<Policy>()
    for (p in policies) for (spec in p.specs) {
      val picks = picks(p, spec, held)
      val rules = spec.rules.filter { it.direction == direction }
      if (picks == false || (direction !in spec.governs && rules.isEmpty())) continue
      if (p.refused != null) {
        refused += p
        continue
      }
      if (p.family == PolicyFamily.CALICO) {
        maybeDenied += p
        continue
      }
      if (direction in spec.governs) if (picks == true) isolating += p else maybeIsolating += p
      for (r in rules) {
        val hit = both(anyOf(r.peers.map { other(it, p.family) }), portOf(r.ports, port, named))
        val denies = r.action == PolicyAction.DENY
        when {
          hit == false -> Unit
          hit == null || picks == null -> if (denies) maybeDenied += p else maybeAllowed += p
          denies -> denied += p
          else -> allowed[p] = r.l7.isNotEmpty() && allowed[p] != false
        }
      }
    }
    return when {
      denied.isNotEmpty() -> Passage(Passage.State.DENIED, denied.toList())
      refused.isNotEmpty() -> Passage(Passage.State.UNTOLD, refused.toList())
      maybeDenied.isNotEmpty() -> Passage(Passage.State.UNTOLD, maybeDenied.toList())
      allowed.isNotEmpty() -> Passage(Passage.State.ALLOWED, allowed.keys.toList(), someRequests = allowed.values.all { it })
      // What nothing isolates needs no rule to let it through.
      maybeAllowed.isNotEmpty() && (isolating.isNotEmpty() || maybeIsolating.isNotEmpty()) -> Passage(Passage.State.UNTOLD, maybeAllowed.toList())
      isolating.isNotEmpty() -> Passage(Passage.State.CLOSED, isolating.toList())
      maybeIsolating.isNotEmpty() -> Passage(Passage.State.UNTOLD, maybeIsolating.toList())
      else -> Passage(Passage.State.OPEN)
    }
  }

  /** Whether [spec] of [p] may say something of the traffic of [direction] of [end], a pod on the network of its machine: by its labels, or by its machine. */
  private fun reaches(p: Policy, spec: PolicySpec, end: PathEnd, direction: TrafficDirection): Boolean =
    (direction in spec.governs || spec.rules.any { it.direction == direction }) && (spec.nodes || picks(p, spec, end) != false)

  /** Whether [spec] of [p] picks the pod of [end]; null when it cannot be told. */
  private fun picks(p: Policy, spec: PolicySpec, end: PathEnd): Boolean? = if (spec.nodes) false else both(scope(spec.scope, end), spec.selects.matches(labels(p.family, end)))

  private fun labels(family: PolicyFamily, end: PathEnd) = PolicyEndpoints.labels(family, end.pod.namespace, end.pod.labels, end.nsLabels.orEmpty(), end.pod.serviceAccount)

  private fun scope(scope: PolicyNamespaces, end: PathEnd): Boolean? =
    if (scope is PolicyNamespaces.Matching && end.nsLabels == null) null else PolicyEndpoints.inScope(scope, end.pod.namespace, end.nsLabels.orEmpty())

  /** Whether the pod of [end] is the other end [p] names; null when it cannot be told. */
  private fun peer(p: PolicyPeer, family: PolicyFamily, end: PathEnd): Boolean? {
    val told =
      when (p) {
        is PolicyPeer.Pods -> both(scope(p.namespaces, end), p.pods.matches(labels(family, end)))
        // Cilium knows its pods by their labels, never by their address; what another plugin makes of the address of a pod is its own.
        is PolicyPeer.Cidr -> if (family == PolicyFamily.CILIUM) false else inRange(p, end.ips)
        is PolicyPeer.Entity -> if (p.name in PODS) true else if (p.name in NOT_PODS) false else null
        is PolicyPeer.Fqdn -> false
        is PolicyPeer.Service -> if (p.namespace != null && p.namespace != end.pod.namespace) false else null
        is PolicyPeer.Written -> null
      }
    // The traffic of a pod on the network of its machine is that of the machine.
    return if (end.onHost && p != PolicyPeer.Entity("all")) null else told
  }

  /** Whether the address [to] is what [p] names; null when it cannot be told. */
  private fun peer(p: PolicyPeer, to: Outside): Boolean? =
    when (p) {
      // A reserved label of Cilium may stand for what is outside.
      is PolicyPeer.Pods -> if ((p.pods as? PolicySelector.Match)?.requirements.orEmpty().any { it.key.startsWith("reserved") }) null else false
      is PolicyPeer.Cidr ->
        if (to.isIp) {
          val held = IpRange.holds(p.cidr, to.host)
          if (held == true && p.except.any { IpRange.holds(it, to.host) == true }) false
          // The address of a machine is not one of a range for each plugin.
          else if (held == true && to.machine != false) null
          else held
        } else if (p.cidr == EVERYWHERE && p.except.isEmpty()) true else null
      is PolicyPeer.Entity ->
        when {
          p.name == "all" -> true
          p.name == "world" -> if (to.isIp) to.machine?.not() else true
          p.name == "world-ipv4" || p.name == "world-ipv6" -> if (!to.isIp) null else if ((':' in to.host) != (p.name == "world-ipv6")) false else to.machine?.not()
          !to.isIp -> false
          // The API server may be outside, at an address its Service does not say.
          p.name == "kube-apiserver" -> null
          else -> if (to.machine == false) false else null
        }
      is PolicyPeer.Fqdn -> if (to.isIp) null else if (p.pattern) to.isNamed(p.name) else to.host == p.name.trim().lowercase().removeSuffix(".")
      is PolicyPeer.Service, is PolicyPeer.Written -> null
    }

  private fun inRange(range: PolicyPeer.Cidr, ips: List<String>): Boolean? {
    // An address left out by one of the exceptions is out, whatever the others say.
    fun out(ip: String) = IpRange.holds(range.cidr, ip) == false || range.except.any { IpRange.holds(it, ip) == true }
    return if (ips.isNotEmpty() && ips.all(::out)) false else null
  }

  /** Whether [port] is among [ports], which may say one of [named] by its name; null for a port not known that the rule limits. */
  private fun portOf(ports: List<PolicyPort>, port: PodPort?, named: List<PodPort>): Boolean? {
    if (ports.isEmpty() || ports.any { it.port == null && it.protocol == null }) return true
    if (port == null) return null
    return ports.any { p ->
      val number = p.port?.toIntOrNull()
      (p.protocol == null || p.protocol.equals(port.protocol, ignoreCase = true)) &&
        when {
          p.port == null -> true
          number != null -> port.number in number..(p.endPort ?: number)
          else -> named.any { it.name == p.port && it.number == port.number && it.protocol == port.protocol }
        }
    }
  }

  /** Any of [told]: none asked is anyone. */
  private fun anyOf(told: List<Boolean?>): Boolean? = if (told.isEmpty() || told.any { it == true }) true else if (told.any { it == null }) null else false

  private fun both(a: Boolean?, b: Boolean?): Boolean? = if (a == false || b == false) false else if (a == null || b == null) null else true

  /** The entities of Cilium that hold every pod, and those that hold none. */
  private val PODS = setOf("all", "cluster")
  private val NOT_PODS = setOf("world", "world-ipv4", "world-ipv6", "host", "remote-node", "kube-apiserver", "health", "init", "unmanaged", "ingress")

  const val DNS = 53
  private const val EVERYWHERE = "0.0.0.0/0"

  // In words

  /** One row for each answer of [paths], from the app [from] to the app [to]. */
  fun rows(paths: List<PathOn>, from: String, to: String): List<Entry> =
    paths.map { p ->
      row(p.ports.joinToString(", ") { it.shown }.ifEmpty { "*" }, p.through, listOf(Side(p.out, from, out = true), Side(p.into, to, out = false)))
    }

  /** The row told when [from] cannot ask [dns] for a name, null when it can or when that cannot be told: without it, no name of a Service leads anywhere. */
  fun dnsRow(from: PathEnd, name: String, dns: PathEnd, policies: List<Policy>): Entry? {
    val out = lookup(from, dns, policies)
    return if (out.stops) row("DNS", false, listOf(Side(out, name, out = true))) else null
  }

  private fun lookup(from: PathEnd, dns: PathEnd, policies: List<Policy>): Passage =
    passage(from, dns.ports, dns.ports.firstOrNull { it.number == DNS && it.protocol == "UDP" } ?: PodPort(DNS, "UDP"), TrafficDirection.EGRESS, policies) { p, family -> peer(p, family, dns) }

  /**
   * The row told when the app [app] of [from] cannot have the address of the name [to]: it cannot ask [dns] (null when that one is
   * not known), it may ask for other names only, or it is let out by that name alone and no rule has Cilium read the answer.
   */
  fun nameRow(from: PathEnd, app: String, to: Outside, dns: PathEnd?, policies: List<Policy>): Entry? {
    if (to.isIp || from.onHost) return null
    if (dns != null) dnsRow(from, app, dns, policies)?.let { return it }
    // What Cilium answers for a name is what its DNS rules list, and there it reads the address a rule by name lets out.
    val names = policies.flatMap { p -> p.specs.filter { picks(p, it, from) != false }.flatMap { it.rules } }.filter { it.direction == TrafficDirection.EGRESS }.flatMap { it.l7 }.filterIsInstance<L7.Dns>()
    if (names.isNotEmpty()) {
      val asked = dns?.let { lookup(from, it, policies) } ?: return null
      return if (asked.someRequests && names.all { to.isNamed(it.pattern) == false }) stopped(asked.by, txt(R.string.netpath_other_names, to.host, named(asked.by))) else null
    }
    val out = toOutside(from, to, policies).out
    return if (out.state == Passage.State.ALLOWED && toOutside(from, to, policies.map(::nameless)).out.stops) unread(out.by, to) else null
  }

  /** Cilium lets a name out at the addresses it read for any pod of the machine, so this app may get through after another. */
  private fun unread(by: List<Policy>, to: Outside): Entry = stopped(by, txt(R.string.netpath_name_unread, to.host, named(by))).copy(ok = null, look = true)

  /** [p] without what its rules let out by a name. */
  private fun nameless(p: Policy): Policy =
    p.copy(
      specs =
        p.specs.map { s ->
          s.copy(rules = s.rules.mapNotNull { r -> if (r.peers.isEmpty()) r else r.peers.filter { it !is PolicyPeer.Fqdn }.takeIf { it.isNotEmpty() }?.let { r.copy(peers = it) } })
        }
    )

  private fun stopped(by: List<Policy>, why: Txt): Entry = Entry("DNS", why, ok = false, target = by.singleOrNull()?.let { Ref(it.kind, it.namespace, it.name, it.group) })

  private class Side(val passage: Passage, val app: String, val out: Boolean)

  private fun row(title: String, through: Boolean?, sides: List<Side>): Entry {
    // What stops it is enough; else what is not told; else what lets it through.
    val told =
      when (through) {
        false -> sides.filter { it.passage.stops }
        null -> sides.filter { it.passage.state == Passage.State.UNTOLD }
        true -> sides.filter { it.passage.state == Passage.State.ALLOWED }
      }
    val policies = told.flatMap { it.passage.by }.distinct()
    return Entry(
      title,
      if (told.isEmpty()) txt(R.string.netpath_open) else told.map(::said).joined("\n"),
      ok = through,
      target = policies.singleOrNull()?.let { Ref(it.kind, it.namespace, it.name, it.group) },
      look = through == null,
    )
  }

  private fun said(side: Side): Txt {
    val by = named(side.passage.by)
    return when (side.passage.state) {
      Passage.State.OPEN -> txt(R.string.netpath_open)
      Passage.State.ALLOWED -> txt(if (side.out) R.string.netpath_out_allowed else R.string.netpath_in_allowed, by).let { if (side.passage.someRequests) txt(R.string.netpath_some_requests, it) else it }
      Passage.State.CLOSED -> txt(if (side.out) R.string.netpath_out_closed else R.string.netpath_in_closed, by)
      Passage.State.DENIED -> txt(if (side.out) R.string.netpath_out_denied else R.string.netpath_in_denied, by)
      Passage.State.UNTOLD ->
        if (side.passage.by.isEmpty()) txt(R.string.netpath_on_host, side.app)
        else if (side.passage.by.all { it.refused != null }) txt(R.string.netpath_refused, by)
        else txt(R.string.netpath_untold, by)
    }
  }

  private fun named(policies: List<Policy>): String = policies.take(NAMES).joinToString(", ") { it.name } + if (policies.size > NAMES) " +${policies.size - NAMES}" else ""

  private const val NAMES = 3
}
