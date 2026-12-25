package casa.nerds.lookout.integrations

import android.content.Context
import android.content.SharedPreferences
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.KeptItems
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What discovery read, kept per cluster so the integrations are known at once next time.
 * [versions] are the versions each API group serves, null when kept by an earlier Lookout that
 * did not read them.
 */
@Serializable
private data class Seen(
  val groups: Set<String>? = null,
  val services: List<ServiceInfo>? = null,
  val nodeOs: List<String>? = null,
  val helm: HelmSeen? = null,
  val versions: Map<String, List<String>>? = null,
  /** The namespaces that hold the status of a Cluster Autoscaler; null when not read. */
  val autoscalerStatus: List<String>? = null,
  /** The Prometheus and Alertmanagers operators run; null when not read. */
  val operated: List<Operated>? = null,
  /** Whether the group of Argo CD serves its Application, which other Argo projects do not; null when not read. */
  val argoApps: Boolean? = null,
  /** The clusters the metrics store holds; null when not read. */
  val storeClusters: StoreClusters? = null,
  /** Whether that group serves the Rollout of Argo Rollouts; null when not read. */
  val argoRollouts: Boolean? = null,
)

/**
 * What was [found] in one cluster and what is turned off there ([disabled]): which of them a read of
 * that cluster asks. [storeClusters] are the clusters its metrics store holds, null when not known.
 */
class ClusterFound(val found: List<Integration>, private val disabled: Set<String>, private val storeClusters: StoreClusters? = null) {
  /** The store every chart and usage figure is read from: one a person named, else the first found and on of [MetricsStores.STORES]. */
  fun metricsStore(): Integration? = MetricsStores.store(found, disabled)

  /** [metricsStore] when its answers are of this cluster alone ([SharedStore.own]). */
  fun ownStore(): Integration? = SharedStore.own(metricsStore(), storeClusters)

  /** What reports on the alerting rules, by [MetricsStores.ruleEngines]. */
  fun ruleEngines(): List<Integration> = MetricsStores.ruleEngines(found, disabled)

  fun isEnabled(integration: Integration): Boolean = integration.id !in disabled

  /** The first enabled integration of these kinds: one a person named, else in the order of [kinds]. */
  fun active(vararg kinds: IntegrationKind): Integration? {
    val on = found.filter { it.kind in kinds && it.id !in disabled && !it.unread }
    return on.firstOrNull { it.given != null } ?: kinds.firstNotNullOfOrNull { k -> on.firstOrNull { it.kind == k } }
  }
}

/** Integrations found in the selected cluster, and which ones the user turned off; what was kept of any other is read by its key ([of], [knownFor]). */
class Integrations internal constructor(private val prefs: SharedPreferences, private val seenPrefs: SharedPreferences) {
  constructor(context: Context) : this(context.getSharedPreferences("integrations", Context.MODE_PRIVATE), context.getSharedPreferences("discovery", Context.MODE_PRIVATE))

  private val _found = MutableStateFlow<List<Integration>?>(null)
  val found: StateFlow<List<Integration>?> = _found.asStateFlow()
  private val _problem = MutableStateFlow<ReadFailure?>(null)

  /** Why the last discovery could not read the API groups or the services, put in its kind. */
  val problem: StateFlow<ReadFailure?> = _problem.asStateFlow()

  /** Puts a failure of discovery in its kind as the reads of the cluster in use do; set by the application. */
  @Volatile var diagnose: (Throwable) -> ReadFailure = { ReadFailure.of(it) }
  @Volatile private var seen = Seen()
  private val _disabled = MutableStateFlow<Set<String>>(emptySet())
  val disabled: StateFlow<Set<String>> = _disabled.asStateFlow()
  private val _mimirTenant = MutableStateFlow(Mimir.DEFAULT_TENANT)

  /** The tenant named on every request to the Mimir of the cluster in use. */
  val mimirTenant: StateFlow<String> = _mimirTenant.asStateFlow()
  private val _lokiTenant = MutableStateFlow(Loki.NO_TENANT)

  /** The tenant named on every request to the Loki of the cluster in use, [Loki.NO_TENANT] for none. */
  val lokiTenant: StateFlow<String> = _lokiTenant.asStateFlow()
  private val _storeClusters = MutableStateFlow<StoreClusters?>(null)

  /** The clusters found in the metrics store of the cluster in use; null until it was asked. */
  val storeClusters: StateFlow<StoreClusters?> = _storeClusters.asStateFlow()
  private val _storeUntold = MutableStateFlow(false)

  /** Whether the metrics store of the cluster in use was asked which clusters it holds and never told: what it answers may be of several. */
  val storeUntold: StateFlow<Boolean> = _storeUntold.asStateFlow()
  private val _storeChoice = MutableStateFlow<String?>(null)

  /** What a person chose to read of a store that holds several clusters: a [StoreCluster.matcher], [SharedStore.EVERY], or null for no choice made. */
  val storeChoice: StateFlow<String?> = _storeChoice.asStateFlow()

  /** The services a person named in the cluster in use. */
  @Volatile private var given: List<GivenService> = emptyList()
  @Volatile private var cluster: String? = null
  private val _known = MutableStateFlow(Known(null, null, emptySet(), null))

  /**
   * [found], [disabled] and [problem] in one value with the cluster they are about, so a screen
   * about one cluster never shows what was found in another while the one in use changes.
   */
  val known: StateFlow<Known> = _known.asStateFlow()

  /**
   * What is known of the integrations of [cluster], the one in use. [nodesRead] says whether
   * discovery ever read the OS of a node there: until then nothing says it does not run Talos.
   * [gap] is why no metrics store was found, null when one was.
   */
  data class Known(val cluster: String?, val found: List<Integration>?, val disabled: Set<String>, val problem: ReadFailure?, val nodesRead: Boolean = false, val gap: MetricsGap? = null)

  private fun publish() {
    _known.value = Known(cluster, _found.value, _disabled.value, _problem.value, nodesRead = !seen.nodeOs.isNullOrEmpty(), gap = MetricsGap.of(seen.services, _found.value))
  }

  /** Whether the metrics store of the cluster in use answers, as the charts read from it find out. */
  val metricsCircuit = StoreCircuit()

  /** Drops what discovery found for [cluster], keeping its switches; the next discovery looks again. */
  fun forgetFound(cluster: String) {
    seenPrefs.edit().remove(cluster).apply()
    if (this.cluster == cluster) {
      seen = Seen()
      _storeClusters.value = null
      _storeUntold.value = false
      _found.value = null
      publish()
    }
  }

  /** Drops the choices kept for clusters that are gone. */
  fun forget(clusters: Collection<String>) {
    prefs.edit().apply { clusters.forEach { remove(it).remove(tenantKey(it)).remove(lokiTenantKey(it)).remove(storeChoiceKey(it)).remove(metricsKey(it)).remove(givenKey(it)) } }.apply()
    seenPrefs.edit().apply { clusters.forEach(::remove) }.apply()
  }

  fun use(cluster: String?) {
    this.cluster = cluster
    metricsCircuit.retry()
    _problem.value = null
    _mimirTenant.value = cluster?.let(::mimirTenantOf) ?: Mimir.DEFAULT_TENANT
    _lokiTenant.value = cluster?.let(::lokiTenantOf) ?: Loki.NO_TENANT
    _storeChoice.value = cluster?.let { prefs.getString(storeChoiceKey(it), null) }
    given = cluster?.let(::givenIn).orEmpty()
    seen = cluster?.let { seenPrefs.getString(it, null) }?.let { runCatching { Json.decodeFromString(Seen.serializer(), it) }.getOrNull() } ?: Seen()
    _storeClusters.value = seen.storeClusters
    _storeUntold.value = false
    _found.value = if (seen.groups != null || seen.services != null || seen.nodeOs != null) integrationsOf(seen, given) else null
    _disabled.value = cluster?.let { prefs.getStringSet(it, null) }?.toSet() ?: emptySet()
    publish()
  }

  fun isEnabled(i: Integration) = i.id !in _disabled.value

  fun setEnabled(i: Integration, enabled: Boolean) {
    val c = cluster ?: return
    val next = if (enabled) _disabled.value - i.id else _disabled.value + i.id
    _disabled.value = next
    publish()
    prefs.edit().putStringSet(c, next).apply()
  }

  /** Keeps [tenant] for the cluster in use and names it on the requests to its Mimir from now on. */
  fun setMimirTenant(tenant: String) {
    val c = cluster ?: return
    // The clusters held are those of the tenant before.
    if (tenant != _mimirTenant.value) {
      seen = seen.copy(storeClusters = null)
      seenPrefs.edit().putString(c, Json.encodeToString(Seen.serializer(), seen)).apply()
      _storeClusters.value = null
      _storeUntold.value = false
    }
    _mimirTenant.value = tenant
    prefs.edit().putString(tenantKey(c), tenant).apply()
    _found.value = _found.value?.map { within(Mimir.withTenant(it, tenant), seen) }
    publish()
  }

  /** Keeps [tenant] for the cluster in use and names it on the requests to its Loki from now on. */
  fun setLokiTenant(tenant: String) {
    val c = cluster ?: return
    _lokiTenant.value = tenant
    prefs.edit().putString(lokiTenantKey(c), tenant).apply()
    _found.value = _found.value?.map { Loki.withTenant(it, tenant) }
    publish()
  }

  /** Keeps [choice] of what to read of the metrics store for the cluster in use ([storeChoice]). */
  fun chooseStoreCluster(choice: String) {
    val c = cluster ?: return
    _storeChoice.value = choice
    prefs.edit().putString(storeChoiceKey(c), choice).apply()
    _found.value = _found.value?.map { within(it, seen) }
    publish()
  }

  /**
   * Names [service] in the cluster in use, in the place of one given before on the same port. It is
   * on, whatever the switch of what was found there said.
   */
  fun give(service: GivenService) {
    val c = cluster ?: return
    keepGiven(c, given.filter { it.service.toString() != service.service.toString() } + service)
    _found.value?.firstOrNull { it.given == service }?.let { setEnabled(it, true) }
  }

  /** [service] as it would be asked once given, for the tenant named in the cluster in use. */
  fun asked(service: GivenService): Integration = tenanted(GivenService.into(emptyList(), listOf(service)).single(), _mimirTenant.value, _lokiTenant.value)

  private fun tenanted(integration: Integration, mimirTenant: String, lokiTenant: String) = Loki.withTenant(Mimir.withTenant(integration, mimirTenant), lokiTenant)

  /** Forgets [service]: what discovery finds there, if anything, is back. */
  fun takeBack(service: GivenService) {
    val c = cluster ?: return
    keepGiven(c, given - service)
  }

  private fun keepGiven(cluster: String, services: List<GivenService>) {
    given = services
    prefs.edit().putString(givenKey(cluster), Json.encodeToString(ListSerializer(GivenService.serializer()), services)).apply()
    if (_found.value != null) _found.value = integrationsOf(seen, services)
    publish()
  }

  /** Whether discovery read the Services of the cluster in use and saw none with the name and the port of [service]. */
  fun unseen(service: ServiceRef): Boolean {
    val services = seen.services.orEmpty()
    return services.isNotEmpty() && services.none { it.namespace == service.namespace && it.name == service.name && service.port in it.ports }
  }

  /** [integration] asked for the cluster picked among those of its store, and an Alertmanager with what tells this cluster's alerts from the others'. */
  private fun within(integration: Integration, seen: Seen, choice: String? = _storeChoice.value): Integration {
    val held = seen.storeClusters
    val picked = held?.let { SharedStore.pick(it.clusters, choice) }
    val clusters = if (integration.kind == IntegrationKind.ALERTMANAGER) AlertClusters.of(held?.clusters.orEmpty(), picked, seen.operated.orEmpty()) else null
    return integration.copy(within = picked.takeIf { held?.store == integration.id }, clusters = clusters)
  }

  /** The source of metrics last found for [cluster], by name: a page offers its Metrics tab from its first frame. */
  fun lastMetrics(cluster: String): String? = prefs.getString(metricsKey(cluster), null)

  /** Keeps [source] as the source of metrics found for [cluster]. */
  fun keepMetrics(cluster: String, source: String) {
    if (lastMetrics(cluster) != source) prefs.edit().putString(metricsKey(cluster), source).apply()
  }

  private val inUse: ClusterFound
    get() = ClusterFound(_found.value.orEmpty(), _disabled.value)

  /** [ClusterFound.metricsStore] of the cluster in use. */
  fun metricsStore(): Integration? = inUse.metricsStore()

  /** Whether the store in use was never asked which clusters it holds, or not since its tenant changed: a discovery asks it. */
  fun storeUnasked(): Boolean = metricsStore()?.let { it.id != _storeClusters.value?.store } == true

  /** [ClusterFound.active] of the cluster in use. */
  fun active(vararg kinds: IntegrationKind): Integration? = inUse.active(*kinds)

  /**
   * The integrations the last discovery of [cluster] found, null when it never ran, and the
   * ones turned off there: what is kept on the phone, for any cluster, with no call made.
   */
  fun knownFor(cluster: String): Pair<List<Integration>?, Set<String>> {
    val kept = seenPrefs.getString(cluster, null)?.let { runCatching { Json.decodeFromString(Seen.serializer(), it) }.getOrNull() }
    val found = kept?.let { integrationsOf(it, givenIn(cluster), mimirTenantOf(cluster), lokiTenantOf(cluster), prefs.getString(storeChoiceKey(cluster), null)) }
    return found to (prefs.getStringSet(cluster, null)?.toSet() ?: emptySet())
  }

  /**
   * The integrations of [cluster], which [client] is of. Those of the cluster in use are
   * discovered first if that has not finished; of another one (a widget reads it, or a switch
   * left it) only what was kept is told, and nothing is discovered.
   */
  suspend fun of(cluster: String, client: KubeClient): ClusterFound {
    if (this.cluster == cluster) {
      val found = _found.value ?: discover(cluster, client)
      if (this.cluster == cluster) return ClusterFound(found, _disabled.value, _storeClusters.value)
    }
    val (found, disabled) = knownFor(cluster)
    checkTxt(found != null) { txt(R.string.integrations_cluster_changed) }
    return ClusterFound(found.orEmpty(), disabled)
  }

  /** What [read] lists, none when the credentials may not list it: discovery only looks for what is there. */
  private suspend fun <T> refusedAsNone(read: suspend () -> List<T>): List<T> =
    try {
      read()
    } catch (_: ListRefusedException) {
      emptyList()
    }

  /**
   * Reads of [target], the cluster in use, which [client] is of, the API groups, the services, the nodes and whether Helm stores a release. A read
   * that fails keeps what the last good one found, so a flaky link never turns into "nothing
   * found"; it fails only when none of the first three ever worked.
   * Services and nodes are read as far as the credentials allow (`KubeClient.access`): what
   * they do not allow is not a failure.
   */
  suspend fun discover(target: String, client: KubeClient): List<Integration> = coroutineScope {
    checkTxt(cluster == target) { txt(R.string.integrations_cluster_changed) }
    val groups = async { runCatching { client.get("/apis", ApiGroupList.serializer()).groups } }
    val services =
      async { runCatching { refusedAsNone { client.access.list(Listed.SERVICES) { namespace -> client.get(KubeClient.collection("/api/v1", "services", namespace), ServiceList.serializer()).items } }.map(Discovery::kept) } }
    val nodeList = async { runCatching { refusedAsNone { client.access.list(Listed.NODES) { client.listNodes().items } } } }
    val helm = async { runCatching { HelmReads.seen(client) } }
    val autoscaler = async { runCatching { client.autoscalerStatuses() } }
    val g = groups.await()
    val versions = g.getOrNull()?.associate { it.name to it.ordered() }
    val operated = async { versions?.let { runCatching { Operated.read(client, it) }.getOrNull() } }
    val argoServed = async { versions?.get(Argo.GROUP)?.let { runCatching { argoKinds(client, it) }.getOrNull() } }
    val s = services.await()
    val nodes = nodeList.await()
    val n = nodes.map { list -> list.map { it.status.nodeInfo.osImage } }
    val h = helm.await()
    val run = operated.await()
    val argo = argoServed.await()
    // Another cluster was selected meanwhile: what was read is not about it.
    checkTxt(cluster == target) { txt(R.string.integrations_cluster_changed) }
    val failure = g.exceptionOrNull() ?: s.exceptionOrNull() ?: n.exceptionOrNull() ?: h.exceptionOrNull()
    _problem.value = failure?.let(diagnose)
    publish()
    seen =
      Seen(
        g.getOrNull()?.map { it.name }?.toSet() ?: seen.groups,
        s.getOrNull() ?: seen.services,
        n.getOrNull() ?: seen.nodeOs,
        h.getOrNull() ?: seen.helm,
        versions ?: seen.versions,
        autoscaler.await().getOrNull() ?: seen.autoscalerStatus,
        run ?: seen.operated,
        argo?.contains("Application") ?: seen.argoApps,
        seen.storeClusters,
        argo?.contains(ArgoRollouts.ROLLOUT) ?: seen.argoRollouts,
      )
    if (seen.groups == null && seen.services == null && seen.nodeOs == null) throw failure!!
    seenPrefs.edit().putString(target, Json.encodeToString(Seen.serializer(), seen)).apply()
    val all = integrationsOf(seen, given)
    // Switches are kept from the first one set, so a Prometheus a person turned on again stays on.
    if (!prefs.contains(target)) MetricsStores.offAtFirst(all).forEach { setEnabled(it, false) }
    _found.value = all
    publish()
    metricsStore()?.let { store ->
      // What the store holds is asked for whole, whichever cluster of it was picked. One that does not answer keeps what was known.
      val told = runCatching { SharedStore.clusters(Prom(client, store.copy(within = null)), nodes.getOrNull().orEmpty().map { it.metadata.name }) }
      val held = told.getOrNull()
      if (cluster == target) _storeUntold.value = storeUnasked() && told.exceptionOrNull()?.let(::leavesDoubt) == true
      if (held != null && cluster == target) {
        seen = seen.copy(storeClusters = StoreClusters(store.id, held))
        seenPrefs.edit().putString(target, Json.encodeToString(Seen.serializer(), seen)).apply()
        _storeClusters.value = seen.storeClusters
        _found.value = _found.value?.map { within(it, seen) }
        publish()
      }
    }
    _found.value ?: all
  }

  /** Whether a store that ended the question with [e] still draws charts, of clusters nobody knows: one that refuses the credentials draws none. */
  private fun leavesDoubt(e: Throwable): Boolean = e !is CancellationException && !(e is KubeApiException && (e.code == 401 || e.code == 403))

  /** The kinds the group the projects of Argo share serves in its [versions]. */
  private suspend fun argoKinds(client: KubeClient, versions: List<String>): Set<String> =
    versions.flatMapTo(HashSet()) { v -> ApiCatalog.fromResourceList(Argo.GROUP, v, client.raw("/apis/${Argo.GROUP}/$v")).map { it.kind } }

  private fun integrationsOf(seen: Seen, given: List<GivenService>, mimirTenant: String = _mimirTenant.value, lokiTenant: String = _lokiTenant.value, choice: String? = _storeChoice.value) =
    GivenService.into(
        Discovery.fromNodes(seen.nodeOs.orEmpty()) + Discovery.fromServices(seen.services.orEmpty(), seen.operated.orEmpty()) + Discovery.fromGroups(seen.groups.orEmpty(), seen.versions, seen.argoApps, seen.argoRollouts) + Discovery.fromHelm(seen.helm) +
        Discovery.fromAutoscaler(seen.autoscalerStatus, seen.services.orEmpty()),
        given,
      )
      .map { within(tenanted(it, mimirTenant, lokiTenant), seen, choice) }

  /** Where the Mimir tenant of [cluster] is kept, next to its switches. */
  private fun tenantKey(cluster: String) = "mimir-tenant|$cluster"

  private fun lokiTenantKey(cluster: String) = "loki-tenant|$cluster"

  private fun mimirTenantOf(cluster: String): String = prefs.getString(tenantKey(cluster), null) ?: Mimir.DEFAULT_TENANT

  private fun lokiTenantOf(cluster: String): String = prefs.getString(lokiTenantKey(cluster), null) ?: Loki.NO_TENANT

  private fun storeChoiceKey(cluster: String) = "metrics-cluster|$cluster"

  private fun givenKey(cluster: String) = "given|$cluster"

  private fun givenIn(cluster: String): List<GivenService> =
    prefs.getString(givenKey(cluster), null)?.let { runCatching { Json.decodeFromString(ListSerializer(GivenService.serializer()), it) }.getOrNull() }.orEmpty()

  private fun metricsKey(cluster: String) = "metrics-source|$cluster"

  companion object {
    /** Every alert [am] knows, or one of its replicas, asked at [base]. */
    suspend fun alerts(client: KubeClient, am: Integration, base: String = am.service!!.proxyPath(am.pathPrefix)): List<AmAlert> =
      client.get("$base/api/v2/alerts?active=true&silenced=true&inhibited=true", KeptItems(AmAlert.serializer())).let { am.clusters?.mark(it) ?: it }

    suspend fun silences(client: KubeClient, am: Integration): List<AmSilence> =
      client.get(am.service!!.proxyPath(am.pathPrefix + "/api/v2/silences"), KeptItems(AmSilence.serializer()))

    /** Every Argo CD Application served at [version], or those of [namespace]. */
    suspend fun argoApps(client: KubeClient, version: String, namespace: String? = null): List<ArgoApp> =
      client.get(KubeClient.collection("/apis/${Argo.GROUP}/$version", "applications", namespace), ArgoAppList.serializer()).items

    /** Every Rook CephCluster served at [version], or those of [namespace]. */
    suspend fun cephClusters(client: KubeClient, version: String, namespace: String? = null): List<CephCluster> =
      client.get(KubeClient.collection("/apis/${Ceph.GROUP}/$version", "cephclusters", namespace), CephClusterList.serializer()).items
  }
}
