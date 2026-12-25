package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.IpRange
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.Leases
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.math.BigInteger
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * The pools the addresses of LoadBalancer Services come from, those of Cilium and of MetalLB, and
 * the one machine that answers for such an address on its network (L2): with none, the address is
 * given and nothing answers there.
 */
object AddressPools {
  const val CILIUM = "cilium.io"
  const val CILIUM_POOL = "CiliumLoadBalancerIPPool"
  const val CILIUM_POOLS = "ciliumloadbalancerippools"
  const val POLICY = "CiliumL2AnnouncementPolicy"
  const val POLICIES = "ciliuml2announcementpolicies"

  const val METALLB = "metallb.io"
  const val METALLB_POOL = "IPAddressPool"
  const val METALLB_POOLS = "ipaddresspools"
  const val STATUS = "ServiceL2Status"
  const val STATUSES = "servicel2statuses"

  /** The class of a Service that asks for an L2 announcement and nothing else; a Service of any other class is left alone. */
  private const val L2_CLASS = "io.cilium/l2-announcer"

  /** The lease by which the machines agree on which one announces a Service is named after this and the Service. */
  const val LEASE = "cilium-l2announce"

  /** What a lease may be late by, past the time it was taken for: the clock of the device and those of the machines differ. */
  private val SILENT: Duration = Duration.ofMinutes(5)

  private const val A_DAY = 86_400L

  /** The addresses [service] was given. */
  fun addresses(service: JsonObject): List<String> = service.list("status", "loadBalancer", "ingress").mapNotNull { it.text("ip") }.distinct()

  /** The ranges of [pool], a CIDR or two ends each; those of an older Cilium were CIDRs alone. */
  fun ranges(pool: JsonObject): List<String> {
    val blocks = (pool.list("spec", "blocks") + pool.list("spec", "cidrs")).mapNotNull { b -> b.text("cidr") ?: b.text("start")?.let { first -> listOfNotNull(first, b.text("stop")).joinToString("-") } }
    return blocks + pool.list("spec", "addresses").mapNotNull { it.text() }
  }

  /** Whether [pool] has [address] in one of its ranges. */
  fun holds(pool: JsonObject, address: String): Boolean =
    ranges(pool).any { range ->
      val ends = range.split('-').map { it.trim() }
      if (ends.size == 2) IpRange.between(ends[0], ends[1], address) == true else IpRange.holds(range, address) == true
    }

  /** Whether [pool] gave [service] its [address]: MetalLB writes the name of the pool on the Service, for Cilium the ranges tell. */
  fun gave(pool: JsonObject, service: JsonObject, address: String): Boolean {
    val named = if (pool.text("kind") == METALLB_POOL) FROM_POOL.firstNotNullOfOrNull { service.text("metadata", "annotations", it) } else null
    return if (named != null) named == pool.text("metadata", "name") else holds(pool, address)
  }

  private val FROM_POOL = listOf("metallb.io/ip-allocated-from-pool", "metallb.universe.tf/ip-allocated-from-pool")

  /** How many addresses of [pool] are free, and how many are given; null where its controller does not count them. */
  private fun free(pool: JsonObject): String? = counted(pool, "cilium.io/IPsAvailable") ?: summed(pool, "availableIPv4", "availableIPv6")

  private fun given(pool: JsonObject): String? = counted(pool, "cilium.io/IPsUsed") ?: summed(pool, "assignedIPv4", "assignedIPv6")

  /** Cilium writes each count as the message of a condition. */
  private fun counted(pool: JsonObject, type: String): String? = pool.condition(type).text("message")?.toBigIntegerOrNull()?.let(::short)

  private fun summed(pool: JsonObject, vararg fields: String): String? =
    fields.mapNotNull { pool.text("status", it)?.toBigIntegerOrNull() }.takeIf { it.isNotEmpty() }?.fold(BigInteger.ZERO, BigInteger::add)?.let(::short)

  /** A range of IPv6 has more addresses than anybody counts. */
  private fun short(count: BigInteger): String = if (count > MANY) "> 1M" else "$count"

  private val MANY = BigInteger.valueOf(1_000_000)

  /** What [pool] overlaps: Cilium gives nothing from the newer of two pools that share an address. Null when it overlaps nothing. */
  fun overlap(pool: JsonObject): Txt? {
    val conflict = pool.condition("cilium.io/PoolConflict").takeIf { it.isTrue() } ?: return null
    val said = conflict.text("message").orEmpty()
    val (mine, other, name) = OVERLAP.find(said)?.destructured ?: return if (said.isEmpty()) txt(R.string.ap_overlaps_some) else raw(said)
    return if (name == pool.text("metadata", "name")) txt(R.string.ap_overlaps_itself, mine, other) else txt(R.string.ap_overlaps, name, other)
  }

  private val OVERLAP = Regex("'([^']+)' overlaps \\w+ '([^']+)' from IP Pool '([^']+)'")

  /** Whether [policy] has the machines announce the load balancer addresses of [service]. */
  fun announces(policy: JsonObject, service: JsonObject): Boolean {
    if (policy.text("spec", "loadBalancerIPs") != "true" || (service.text("spec", "loadBalancerClass") ?: L2_CLASS) != L2_CLASS) return false
    val selector = policy.at("spec", "serviceSelector") ?: return true
    val (namespace, name) = Attention.named(service)
    return LabelSelectors.matches(selector, ObjectFacts.labels(service) + mapOf("io.kubernetes.service.namespace" to namespace, "io.kubernetes.service.name" to name))
  }

  /** The names the lease of the Service [name] of [namespace] may have: a dash between both up to Cilium 1.20, a dot after it. */
  fun leases(namespace: String, name: String): List<String> = listOf("$LEASE-$namespace-$name", "$LEASE-$namespace.$name")

  /** The machine that answers for an address, or last did: it is [silent] since then. */
  data class Announcer(val node: String, val silent: Instant? = null)

  /** Who holds the one of [leases] that was renewed last: that of a machine that died before an upgrade changed the name stays held. Null when none is held. */
  fun announcer(leases: List<JsonObject>, now: Instant): Announcer? {
    val (lease, node) = leases.mapNotNull { l -> Leases.holder(l)?.let { l to it } }.maxByOrNull { (l, _) -> renewed(l) ?: Instant.MIN } ?: return null
    return Announcer(node, renewed(lease).takeUnless { it == null || fresh(lease, now) })
  }

  private fun renewed(lease: JsonObject): Instant? = time(lease.at("spec", "renewTime"))

  /** Whether [lease] was renewed lately, or given up: the machine that stops cleanly writes when, and another takes it in the minutes that follow. */
  fun fresh(lease: JsonObject, now: Instant): Boolean {
    val lasts = Duration.ofSeconds((lease.text("spec", "leaseDurationSeconds")?.toLongOrNull() ?: 0).coerceIn(0, A_DAY))
    return renewed(lease)?.let { !now.isAfter(it + lasts + SILENT) } ?: false
  }

  /**
   * The time it is for the machines: the one of all the [leases] of the cluster renewed last, as the
   * clock of the device may be ahead and the read is of a while ago, or [now] when it is earlier, as
   * a machine whose clock was ahead leaves a lease dated later than now.
   */
  fun clock(leases: List<JsonObject>, now: Instant): Instant = leases.mapNotNull(::renewed).maxOrNull()?.let { minOf(it, now) } ?: now

  /** Whether a machine announces an address at [at], or did lately, by the [leases] of the cluster. */
  fun announcing(leases: List<JsonObject>, at: Instant): Boolean = leases.any { it.text("metadata", "name").orEmpty().startsWith(LEASE) && fresh(it, at) }

  /** Whether a policy among [policies] has [service] announced, and had the time to. */
  private fun asked(policies: List<JsonObject>, service: JsonObject, now: Instant): Boolean = policies.any { announces(it, service) && !Conditions.settingUp(it, now) }

  /**
   * The address of [service] that a machine is to announce once a policy asks for it; null when it
   * has none, was just made or leaves. One without a pod near the machines, for traffic kept to
   * them (`Local`), is announced by none as it should: its pods say why.
   */
  private fun due(service: JsonObject, now: Instant): String? =
    addresses(service).firstOrNull()?.takeUnless { service.text("metadata", "deletionTimestamp") != null || Conditions.settingUp(service, now) || service.text("spec", "externalTrafficPolicy") == "Local" }

  /** What to say of [policy] when no machine announces any address of the cluster, though Cilium is set to: how many of [services] it leaves without; null for none. */
  fun unheard(policy: JsonObject, services: List<JsonObject>, now: Instant): Txt? {
    val count = services.count { due(it, now) != null && asked(listOf(policy), it, now) }
    return if (count == 0) null else plural(R.plurals.ap_unheard, count, count)
  }

  /** What to say of [service] when a policy among [policies] has its address announced and no machine does, by the [leases] of the cluster; null when one does. */
  fun unreached(service: JsonObject, policies: List<JsonObject>, leases: Map<String, JsonObject>, now: Instant): Txt? {
    val address = due(service, now) ?: return null
    if (!asked(policies, service, now)) return null
    val (namespace, name) = Attention.named(service)
    val held = leases(namespace, name).mapNotNull { leases[it] }
    val by = announcer(held, now) ?: return if (held.any { fresh(it, now) }) null else txt(R.string.ap_unreached, address)
    return by.silent?.let { txt(R.string.ap_unreached_since, address, by.node, ObjectFacts.ago(it, now)) }
  }

  /** What is read around a Service for [entries]: null for what could not be. */
  data class Around(val pools: List<JsonObject> = emptyList(), val policies: List<JsonObject> = emptyList(), val leases: List<JsonObject>? = null, val statuses: List<JsonObject> = emptyList())

  /** For the page of [service], the pool that gave each of its addresses, and the machine that answers there. */
  fun entries(service: JsonObject, around: Around, now: Instant): List<Entry> {
    val addresses = addresses(service)
    val from = addresses.mapNotNull { a -> around.pools.filter { gave(it, service, a) }.minByOrNull { if (overlap(it) == null) 0 else 1 }?.let { it to a } }.groupBy({ it.first }, { it.second })
    val pools =
      from.map { (pool, given) ->
        val gives = if (addresses.size == 1) txt(R.string.ap_gave_it) else txt(R.string.ap_gave, given.joinToString())
        Entry(pool.text("metadata", "name").orEmpty(), listOfNotNull(gives, free(pool)?.let { txt(R.string.ap_left, it) }).joined(" · "), target = ref(pool))
      }
    val metal = byMetal(service, around.statuses)
    // A cluster that went from Cilium's announcements to MetalLB may keep the policies and the leases of the first.
    return pools + byCilium(service, around, addresses, now).filter { it.ok != false || metal.isEmpty() } + metal
  }

  private fun byCilium(service: JsonObject, around: Around, addresses: List<String>, now: Instant): List<Entry> {
    if (around.leases == null || addresses.isEmpty()) return emptyList()
    val by = announcer(around.leases, now) ?: return if (asked(around.policies, service, now) && around.leases.none { fresh(it, now) }) listOf(Entry(addresses.joinToString(), txt(R.string.ap_nobody), ok = false)) else emptyList()
    val said = by.silent?.let { txt(R.string.ap_silent, ObjectFacts.ago(it, now)) } ?: txt(R.string.ap_answers)
    return listOf(Entry(by.node, said, ok = false.takeIf { by.silent != null }, target = Ref("Node", null, by.node)))
  }

  private fun byMetal(service: JsonObject, statuses: List<JsonObject>): List<Entry> {
    val (namespace, name) = Attention.named(service)
    return statuses
      .filter { it.text("status", "serviceNamespace") == namespace && it.text("status", "serviceName") == name }
      .mapNotNull { status ->
        val node = status.text("status", "node")?.ifEmpty { null } ?: return@mapNotNull null
        val through = status.list("status", "interfaces").mapNotNull { it.text("name") }.joinToString().ifEmpty { null }
        Entry(node, listOfNotNull(txt(R.string.ap_answers), through?.let(::raw)).joined(" · "), target = Ref("Node", null, node))
      }
      .distinct()
  }

  private fun ref(pool: JsonObject): Ref {
    val metal = pool.text("kind") == METALLB_POOL
    return Ref(if (metal) METALLB_POOL else CILIUM_POOL, pool.namespace(), pool.text("metadata", "name").orEmpty(), if (metal) METALLB else CILIUM)
  }

  /** The LoadBalancer Services of the cluster: [items], or why they are not known. */
  data class Takers(val items: List<JsonObject> = emptyList(), val failed: ReadFailure? = null)

  /** A pool of either: how many of its addresses are left, its ranges, who may have one, and among [takers], null when not asked for, who has one. */
  fun page(pool: JsonObject, takers: Takers? = null): KindPage {
    val overlap = overlap(pool)
    val free = free(pool)
    val spec = pool.at("spec")
    val allocation = spec.at("serviceAllocation")
    val rows =
      listOfNotNull(
        ranges(pool).takeIf { it.isNotEmpty() }?.let { row(R.string.label_ap_ranges, it.joinToString()) },
        (LabelSelectors.text(spec.at("serviceSelector")) ?: allocation.list("serviceSelectors").mapNotNull(LabelSelectors::text).joinToString(" / ").ifEmpty { null })?.let { row(R.string.label_ap_services, it) },
        (allocation.list("namespaces").mapNotNull { it.text() } + allocation.list("namespaceSelectors").mapNotNull(LabelSelectors::text)).joinToString().ifEmpty { null }?.let { row(R.string.label_namespaces, it) },
        if (spec.text("autoAssign") == "false") row(R.string.label_ap_given, txt(R.string.ap_asked)) else null,
        if (spec.text("allowFirstLastIPs") == "No") row(R.string.label_ap_kept, txt(R.string.ap_ends)) else null,
        if (spec.text("avoidBuggyIPs") == "true") row(R.string.label_ap_kept, ".0, .255") else null,
      )
    val has =
      takers?.items.orEmpty()
        .mapNotNull { s -> addresses(s).filter { gave(pool, s, it) }.takeIf { it.isNotEmpty() }?.let { s to it } }
        .sortedWith(compareBy({ (s, _) -> s.namespace() }, { (s, _) -> s.text("metadata", "name") }))
    return KindPage(
      listOfNotNull(given(pool)?.let { stat(it, R.string.stat_ap_given) }, free?.let { stat(it, R.string.stat_ap_free) }),
      rows,
      takers?.let { txt(R.string.list_ap_services) },
      has.map { (s, addresses) ->
        val (namespace, name) = Attention.named(s)
        Entry(name, raw(listOf(namespace, addresses.joinToString()).joinToString(" · ")), target = Ref("Service", namespace, name))
      },
      headline = if (overlap != null) txt(R.string.ap_gives_nothing) else null,
      problem = overlap,
      health = PageHealth.WARN.takeIf { overlap != null },
      empty = if (takers == null) null else txt(R.string.ap_no_service),
      failed = takers?.failed,
      stopped = if (overlap == null && spec.text("disabled") == "true") txt(R.string.ap_disabled) else null,
    )
  }
}
