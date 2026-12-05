package casa.nerds.lookout.ui.now

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import java.time.Duration
import java.time.Instant
import casa.nerds.lookout.data.ClusterData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface NowUiState {
  /** The stored clusters are still being read. */
  data object Starting : NowUiState

  data object NoCluster : NowUiState

  /**
   * What is known so far: each part fills in as its call answers, and a poll keeps showing the
   * previous values until the new ones land.
   */
  data class Ready(
    val cluster: String,
    val server: String?,
    /** From pods and nodes; null until both answered once. */
    val core: List<AttentionItem>? = null,
    val gitOps: List<AttentionItem> = emptyList(),
    val storage: List<AttentionItem> = emptyList(),
    /** Last log line of the first failing pod, so the card shows the error at once. */
    val firstFailureLog: String? = null,
    val summary: NowSummary = NowSummary(),
    val recent: List<EventRow> = emptyList(),
    /** Why pods or nodes could not be read on the last poll. */
    val problem: String? = null,
    /** Set while the screen shows a snapshot saved by an earlier run: when it was taken. */
    val savedAt: Long? = null,
  ) : NowUiState {
    val items: List<AttentionItem>?
      get() = core?.let { (it + storage + gitOps).sortedBy { i -> i.severity.ordinal } }
  }
}

/** Polls the selected cluster and turns pods, nodes and events into what needs a person. */
@OptIn(ExperimentalCoroutinesApi::class)
class NowViewModel(private val app: LookoutApplication) : ViewModel() {

  private val refreshRequests = Channel<Unit>(Channel.CONFLATED)
  private val _pulling = MutableStateFlow(false)

  /** A refresh the user pulled for is running. */
  val pulling: StateFlow<Boolean> = _pulling.asStateFlow()

  fun refresh() {
    _pulling.value = true
    refreshRequests.trySend(Unit)
  }

  val state: StateFlow<NowUiState> =
    app.clusters.selected
      .flatMapLatest { cluster ->
        if (cluster == null) flow { app.clusters.awaitLoaded(); emit(NowUiState.NoCluster) }
        else
          channelFlow {
            // The last state of this cluster shows at once; a fresh one waits for the next poll.
            val cacheKey = "${cluster.key}|now"
            val cached = app.screens.get<NowUiState.Ready>(cacheKey)
            // Nothing in memory (a cold start): the snapshot saved on disk, while it reads again.
            val saved = if (cached == null) app.nowSnapshots.read(cluster.key) else null
            var current =
              cached?.first
                ?: saved?.let { NowUiState.Ready(cluster.context, cluster.server, it.core, it.gitOps, it.storage, it.firstFailureLog, it.summary, savedAt = it.savedAt) }
                ?: NowUiState.Ready(cluster.context, cluster.server)
            // Every part runs on the main thread between its suspensions, so updates never race.
            var saving: Job? = null
            fun update(change: (NowUiState.Ready) -> NowUiState.Ready) {
              current = change(current)
              app.screens.put(cacheKey, current)
              trySend(current)
              // Saved a moment after the last change, as soon as there is something worth opening on.
              val fresh = current.takeIf { it.core != null && it.savedAt == null } ?: return
              saving?.cancel()
              saving =
                launch {
                  delay(SAVE_DELAY)
                  app.nowSnapshots.write(cluster.key, NowSnapshot(fresh.core, fresh.gitOps, fresh.storage, fresh.firstFailureLog, fresh.summary, System.currentTimeMillis()))
                }
            }
            send(current)
            val data = app.data(cluster)
            follow(data, { current }, ::update)
            // Events and integrations are this screen's own; nodes and pods are shared.
            var wait = cached?.let { (POLL - it.second).coerceAtLeast(0) } ?: 0
            while (true) {
              val pulled = withTimeoutOrNull(wait) { refreshRequests.receive() } != null
              coroutineScope {
                if (pulled) launch { data.refresh(data.nodes, data.pods) }
                poll(::update)
              }
              _pulling.value = false
              wait = POLL
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NowUiState.Starting)

  /**
   * Nodes and pods as the shared lists hold them: each part shows as it lands, and what needs a
   * person is worked out off the main thread once both are in.
   */
  private fun CoroutineScope.follow(data: ClusterData, current: () -> NowUiState.Ready, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    var pods: List<KubePod>? = null
    var nodes: List<KubeNode>? = null
    suspend fun reassess() {
      val p = pods ?: return
      val n = nodes ?: return
      val items = withContext(Dispatchers.Default) { Attention.items(p, n, Instant.now()) }
      update { it.copy(core = items, savedAt = null) }
    }
    launch {
      combine(data.nodes.state, data.pods.state) { n, p -> n.error ?: p.error }.distinctUntilChanged().collect { e -> update { it.copy(problem = e) } }
    }
    launch {
      data.nodes.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { n ->
        nodes = n
        update { it.copy(summary = it.summary.copy(nodesReady = n.count { node -> node.isReady }, nodes = n.size)) }
        reassess()
      }
    }
    launch {
      data.pods.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collectLatest { lines ->
        val light = withContext(Dispatchers.Default) { lines.map { it.asPod() } }
        pods = light
        update { it.copy(summary = it.summary.copy(podsRunning = light.count { pod -> pod.status.phase == "Running" || pod.status.phase == "Succeeded" }, pods = light.size)) }
        reassess()
        val client = app.currentKube()?.second ?: return@collectLatest
        // The few pods that need a person are read whole: container names, the scheduler's message.
        val troubled = light.filter { it.problem != null || it.isUnschedulable }.take(DETAILED)
        if (troubled.isEmpty()) return@collectLatest
        val whole = coroutineScope { troubled.map { t -> async { runCatching { client.getPod(t.metadata.namespace.orEmpty(), t.metadata.name) }.getOrNull() } }.awaitAll() }.filterNotNull().associateBy { it.metadata.name to it.metadata.namespace }
        pods = light.map { whole[it.metadata.name to it.metadata.namespace] ?: it }
        reassess()
        val firstFailing = current().core?.filterIsInstance<AttentionItem.FailingWorkload>()?.firstOrNull()?.pods?.firstOrNull() ?: return@collectLatest
        val container = firstFailing.status.containerStatuses.maxByOrNull { it.restartCount }?.name?.takeIf { it.isNotEmpty() }
        val log = runCatching { lastLogLine(client, firstFailing.metadata.namespace.orEmpty(), firstFailing.metadata.name, container, previous = firstFailing.restarts > 0) }.getOrNull()
        update { it.copy(firstFailureLog = log) }
      }
    }
  }

  /** Events and integrations: every call starts at once and its part updates when it answers. */
  private suspend fun poll(update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    val client = app.currentKube()?.second ?: return
    coroutineScope {
      launch {
        val events = runCatching { client.listEvents().items }.getOrNull() ?: return@launch
        val (count, recent) =
          withContext(Dispatchers.Default) {
            val hourAgo = Instant.now().minus(Duration.ofHours(1))
            val warnings = events.filter { it.isWarning && (it.lastSeen ?: Instant.MIN).isAfter(hourAgo) }
            warnings.size to EventFold.rows(warnings, warningsOnly = true, foldRepeats = true).take(3)
          }
        update { it.copy(summary = it.summary.copy(warningsLastHour = count), recent = recent) }
      }
      launch {
        // Without integrations the rest of Now still shows.
        if (runCatching { app.integrations.ready(client) }.isFailure) return@launch
        launch {
          val am = app.integrations.active(IntegrationKind.ALERTMANAGER)
          val firing = am?.let { runCatching { Integrations.alerts(client, it).count { a -> !a.silenced } }.getOrNull() }
          update { it.copy(summary = it.summary.copy(firingAlerts = firing)) }
        }
        launch {
          if (app.integrations.active(IntegrationKind.ARGO_CD) == null) return@launch
          val apps = runCatching { Integrations.argoApps(client) }.getOrNull() ?: return@launch
          val items =
            apps
              .filter { it.health == "Degraded" || it.health == "Missing" || it.sync == "OutOfSync" }
              .map { AttentionItem.GitOpsApp(it.metadata.name, it.metadata.namespace, it.sync, it.health) }
          update { it.copy(gitOps = items) }
        }
        launch {
          if (app.integrations.active(IntegrationKind.ROOK_CEPH) == null) return@launch
          val clusters = runCatching { Integrations.cephClusters(client) }.getOrNull() ?: return@launch
          val items =
            clusters
              .filter { it.status.ceph.health != null && it.status.ceph.health != "HEALTH_OK" }
              .map { c -> AttentionItem.Storage(c.status.ceph.health!!, c.status.ceph.details.values.firstOrNull()?.message) }
          update { it.copy(storage = items) }
        }
      }
    }
  }

  /**
   * The kubelet answers 200 with "unable to retrieve container logs ..." once a previous run's
   * log is gone, so that text counts as no log and the current run is read instead.
   */
  private suspend fun lastLogLine(client: casa.nerds.lookout.kube.KubeClient, ns: String, pod: String, container: String?, previous: Boolean): String? {
    for (prev in listOf(previous, false).distinct()) {
      val text = runCatching { client.logs(ns, pod, container, prev, tailLines = 3) }.getOrNull()?.trim().orEmpty()
      if (text.isNotEmpty() && !text.startsWith("unable to retrieve container logs")) {
        return casa.nerds.lookout.ui.logs.LogLine.parse(text.lines().last()).text
      }
    }
    return null
  }

  private companion object {
    const val POLL = 30_000L
    const val SAVE_DELAY = 1_000L

    /** At most this many troubled pods are read whole each poll. */
    const val DETAILED = 20
  }
}
