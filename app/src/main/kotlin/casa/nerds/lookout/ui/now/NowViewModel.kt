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
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Each count is null until its call answers. */
data class NowSummary(
  val nodesReady: Int? = null,
  val nodes: Int? = null,
  val podsRunning: Int? = null,
  val pods: Int? = null,
  val warningsLastHour: Int? = null,
  /** Null when no Alertmanager is found or it is turned off, or until it answers. */
  val firingAlerts: Int? = null,
)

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
            var current = cached?.first ?: NowUiState.Ready(cluster.context, cluster.server)
            // Every part runs on the main thread between its suspensions, so updates never race.
            fun update(change: (NowUiState.Ready) -> NowUiState.Ready) {
              current = change(current)
              app.screens.put(cacheKey, current)
              trySend(current)
            }
            send(current)
            var wait = cached?.let { (POLL - it.second).coerceAtLeast(0) } ?: 0
            while (true) {
              withTimeoutOrNull(wait) { refreshRequests.receive() }
              poll(::update)
              _pulling.value = false
              wait = POLL
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NowUiState.Starting)

  /** One round: every call starts at once and its part of the screen updates when it answers. */
  private suspend fun poll(update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    val client = app.currentKube()?.second ?: return
    coroutineScope {
      val pods = async { runCatching { client.listPods().items } }
      val nodes = async { runCatching { client.listNodes().items } }
      launch {
        val p = pods.await()
        val n = nodes.await()
        val problem = (p.exceptionOrNull() ?: n.exceptionOrNull())?.let { it.message ?: it::class.simpleName }
        if (problem != null) {
          update { it.copy(problem = problem) }
          return@launch
        }
        val allPods = p.getOrThrow()
        val allNodes = n.getOrThrow()
        val core = Attention.items(allPods, allNodes, Instant.now())
        update {
          it.copy(
            core = core,
            problem = null,
            summary =
              it.summary.copy(
                nodesReady = allNodes.count { node -> node.isReady },
                nodes = allNodes.size,
                podsRunning = allPods.count { pod -> pod.status.phase == "Running" || pod.status.phase == "Succeeded" },
                pods = allPods.size,
              ),
          )
        }
        val firstFailing = core.filterIsInstance<AttentionItem.FailingWorkload>().firstOrNull()?.pods?.firstOrNull()
        val log =
          firstFailing?.let { pod ->
            val container = pod.status.containerStatuses.maxByOrNull { it.restartCount }?.name
            runCatching { lastLogLine(client, pod.metadata.namespace.orEmpty(), pod.metadata.name, container, previous = pod.restarts > 0) }.getOrNull()
          }
        update { it.copy(firstFailureLog = log) }
      }
      launch {
        val events = runCatching { client.listEvents().items }.getOrNull() ?: return@launch
        val hourAgo = Instant.now().minus(Duration.ofHours(1))
        val warnings = events.filter { it.isWarning && (it.lastSeen ?: Instant.MIN).isAfter(hourAgo) }
        update { it.copy(summary = it.summary.copy(warningsLastHour = warnings.size), recent = EventFold.rows(warnings, warningsOnly = true, foldRepeats = true).take(3)) }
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
  }
}
