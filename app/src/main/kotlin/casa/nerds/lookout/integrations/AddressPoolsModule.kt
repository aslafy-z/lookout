package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.AddressPools.CILIUM
import casa.nerds.lookout.integrations.AddressPools.CILIUM_POOL
import casa.nerds.lookout.integrations.AddressPools.CILIUM_POOLS
import casa.nerds.lookout.integrations.AddressPools.METALLB
import casa.nerds.lookout.integrations.AddressPools.METALLB_POOL
import casa.nerds.lookout.integrations.AddressPools.METALLB_POOLS
import casa.nerds.lookout.integrations.AddressPools.POLICIES
import casa.nerds.lookout.integrations.AddressPools.POLICY
import casa.nerds.lookout.integrations.AddressPools.STATUS
import casa.nerds.lookout.integrations.AddressPools.STATUSES
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Leases
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.LoadBalancers
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** What Now reads of the addresses: the [pools] and the [policies] of Cilium, and where a policy has addresses announced, the [services] and the [leases] that say which machine does; null for leases that could not be read. With none that says so, [on] is whether Cilium is set to announce. */
data class AddressLists(
  val pools: List<JsonObject>,
  val policies: List<JsonObject> = emptyList(),
  val services: List<JsonObject> = emptyList(),
  val leases: List<JsonObject>? = null,
  val on: Boolean = false,
)

/** The Services whose address no machine announces, and the pools that give nothing as they overlap another. */
object AddressPoolsModule : IntegrationModule<AddressLists> {
  override val kind = IntegrationKind.CILIUM_LB_IPAM

  override val kinds = setOf(IntegrationKind.CILIUM_LB_IPAM, IntegrationKind.METALLB)

  override val known =
    listOf(Known(CILIUM, CILIUM_POOL, listOf("v2", "v2alpha1")), Known(CILIUM, POLICY, listOf("v2alpha1"))) + Known.each(METALLB, listOf("v1beta1"), METALLB_POOL, STATUS)

  override val lists = setOf(Listed(CILIUM, CILIUM_POOLS, namespaced = false), Listed(CILIUM, POLICIES, namespaced = false))

  override val watched = mapOf(CILIUM to setOf(CILIUM_POOL))

  override val pace = ReadPace.WORKLOADS

  override val reasonClass = "address-pool"

  private const val LEASES = "/apis/${Leases.GROUP}/v1/leases?fieldSelector="

  /** The Services before the leases: one made in between then has its own. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): AddressLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val pools = async { kept(kinds, kube, versionOf, CILIUM, CILIUM_POOL, CILIUM_POOLS, namespaced = false) }
    val policies = kept(kinds, kube, versionOf, CILIUM, POLICY, POLICIES, namespaced = false).filter { it.text("spec", "loadBalancerIPs") == "true" }
    val services = if (policies.isEmpty()) emptyList() else services(kube)
    val leases = if (services.isEmpty()) null else everyLease(kube)
    val on = leases != null && !AddressPools.announcing(leases, AddressPools.clock(leases, Instant.now())) && turnedOn(kube)
    AddressLists(pools.await(), policies, services, leases, on).also { kinds.check() }
  }

  /** The leases of the cluster but those of its machines; null when they cannot be read. */
  private suspend fun everyLease(kube: KubeClient): List<JsonObject>? = orNull { IntegrationReads.items(kube.raw(LEASES + "metadata.namespace!%3Dkube-node-lease")) }

  /** Whether the settings of Cilium have it announce addresses: its chart writes the key only then. Not known without them. */
  private suspend fun turnedOn(kube: KubeClient): Boolean = orNull { IntegrationReads.items(kube.raw(SETTINGS)) }.orEmpty().any { it.text("data", "enable-l2-announcements") == "true" }

  private const val SETTINGS = "/api/v1/configmaps?fieldSelector=metadata.name%3Dcilium-config"

  /** None before Kubernetes 1.31, which does not list Services by type. */
  private suspend fun services(kube: KubeClient): List<JsonObject> =
    try {
      LoadBalancers.all(kube).filter { AddressPools.addresses(it).isNotEmpty() }
    } catch (_: ListRefusedException) {
      emptyList()
    } catch (e: KubeApiException) {
      if (e.code == 400) emptyList() else throw e
    }

  /** What [ask] answers, null when it fails: a lease that is not known is not one that nobody holds. */
  private suspend fun <T> orNull(ask: suspend () -> T): T? =
    try {
      ask()
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      null
    }

  /**
   * Without one lease of an announcement renewed lately in the cluster, Cilium does not announce at
   * all, whatever its policies ask for: that was turned off, or MetalLB does it now. When its
   * settings still have it announce, each policy is told once for all its Services: no machine
   * matches it any more, as when the label it looks for was lost.
   */
  override fun problems(read: AddressLists, now: Instant): List<AttentionItem.OfModule> {
    val all = read.leases.orEmpty()
    val at = AddressPools.clock(all, now)
    val leases = all.associateBy { it.text("metadata", "name").orEmpty() }
    val unreached =
      when {
        AddressPools.announcing(all, at) -> read.services.mapNotNull { s -> AddressPools.unreached(s, read.policies, leases, at)?.let { item("Service", "", s, it, failing = true, Reason.DOWN) } }
        read.on -> read.policies.mapNotNull { p -> AddressPools.unheard(p, read.services, at)?.let { item(POLICY, CILIUM, p, it, failing = true, Reason.FAILING) } }
        else -> emptyList()
      }
    val overlaps = read.pools.mapNotNull { p -> AddressPools.overlap(p)?.let { item(CILIUM_POOL, CILIUM, p, it, failing = false, Reason.BLOCKED) } }
    return (unreached + overlaps).sortedWith(compareBy({ it.severity }, { it.namespace }, { it.name }))
  }

  private fun item(kind: String, group: String, obj: JsonObject, message: Txt, failing: Boolean, trouble: String): AttentionItem.OfModule {
    val (namespace, name) = Attention.named(obj)
    return AttentionItem.OfModule(this.kind, kind, group, namespace, name, message, failing, trouble)
  }

  /**
   * What is wrong with the address of [service], by its own leases: as [problems] tells it, for a
   * cluster where Cilium is set to announce addresses or does. That is read once no machine is
   * found, and every lease only when the settings do not tell.
   */
  private suspend fun unreached(kube: KubeClient, service: JsonObject, policies: List<JsonObject>, own: List<JsonObject>, at: Instant): Txt? {
    val said = AddressPools.unreached(service, policies, own.associateBy { it.text("metadata", "name").orEmpty() }, at) ?: return null
    if (turnedOn(kube)) return said
    val every = everyLease(kube) ?: return null
    return said.takeIf { AddressPools.announcing(every, AddressPools.clock(every, at)) }
  }

  /** Behind the address of a Service: the pool it is from, and the machine that answers there. */
  override suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): EntryList? = coroutineScope {
    val namespace = of.namespace
    if (of.group.isNotEmpty() || of.kind != "Service" || namespace == null || of.found.none { !it.unread && it.kind in kinds }) return@coroutineScope null
    val service = of.json()
    if (service.text("spec", "type") != LoadBalancers.TYPE || AddressPools.addresses(service).isEmpty()) return@coroutineScope null
    suspend fun all(group: String, kind: String, plural: String) = IntegrationReads.labelled(kube, versionOf, group, kind, plural, namespace = null)
    val pools = listOf(async { all(CILIUM, CILIUM_POOL, CILIUM_POOLS) }, async { all(METALLB, METALLB_POOL, METALLB_POOLS) })
    val policies = async { all(CILIUM, POLICY, POLICIES) }
    val statuses = async { all(METALLB, STATUS, STATUSES) }
    val asked = policies.await().isNotEmpty()
    // Named after the Service, so asked for by name wherever Cilium runs.
    val leases = if (asked) AddressPools.leases(namespace, of.name).map { async { orNull { kube.rawAt(LEASES + "metadata.name%3D$it") } } }.awaitAll() else emptyList()
    val own = leases.filterNotNull().flatMap { (list, _) -> IntegrationReads.items(list) }
    val at = leases.firstNotNullOfOrNull { it?.second } ?: Instant.now()
    val wrong = if (asked && null !in leases) unreached(kube, service, policies.await(), own, at) else null
    val entries = AddressPools.entries(service, AddressPools.Around(pools.awaitAll().flatten(), own, statuses.await(), wrong), at)
    if (entries.isEmpty() && wrong == null) null else EntryList("address", txt(R.string.list_ap_address), entries, problem = wrong)
  }

  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    if (!pooled(of.group, of.kind)) return@coroutineScope null
    val takers =
      async {
        try {
          AddressPools.Takers(LoadBalancers.all(kube))
        } catch (e: Exception) {
          if (e is CancellationException) throw e
          if ((e as? KubeApiException)?.code == 400) null else AddressPools.Takers(failed = ReadFailure.of(e))
        }
      }
    AddressPools.page(of.json(), takers.await())
  }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = if (pooled(group, kind)) AddressPools.page(obj) else null

  private fun pooled(group: String, kind: String): Boolean = group == CILIUM && kind == CILIUM_POOL || group == METALLB && kind == METALLB_POOL

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.DOWN -> R.string.now_group_ap_unreached
      Reason.FAILING -> R.string.now_group_ap_unheard
      else -> R.string.now_group_ap_overlap
    }
}
