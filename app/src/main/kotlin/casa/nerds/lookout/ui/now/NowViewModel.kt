package casa.nerds.lookout.ui.now

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

data class NowSummary(
  val nodesReady: Int,
  val nodes: Int,
  val podsRunning: Int,
  val pods: Int,
  val warningsLastHour: Int,
  /** Null when no Alertmanager is found or it is turned off. */
  val firingAlerts: Int?,
)

sealed interface NowUiState {
  data object NoCluster : NowUiState

  data class Loading(val cluster: String) : NowUiState

  data class Failed(val cluster: String, val server: String?, val message: String) : NowUiState

  data class Ready(
    val cluster: String,
    val server: String?,
    val items: List<AttentionItem>,
    /** Last log lines of the first failing pod, so the card shows the error at once. */
    val firstFailureLog: String?,
    val summary: NowSummary,
    val recent: List<EventRow>,
    val checkedAt: Instant,
  ) : NowUiState
}

/** Polls the selected cluster and turns pods, nodes and events into what needs a person. */
@OptIn(ExperimentalCoroutinesApi::class)
class NowViewModel(private val app: LookoutApplication) : ViewModel() {

  val state: StateFlow<NowUiState> =
    app.clusters.selected
      .flatMapLatest { cluster ->
        if (cluster == null) flowOf<NowUiState>(NowUiState.NoCluster)
        else
          flow<NowUiState> {
            emit(NowUiState.Loading(cluster.context))
            while (true) {
              emit(load(cluster.context, cluster.server))
              delay(POLL)
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NowUiState.NoCluster)

  private suspend fun load(name: String, server: String?): NowUiState =
    try {
      val (_, client) = app.currentKube() ?: return NowUiState.NoCluster
      kotlinx.coroutines.coroutineScope {
        val pods = async { client.listPods().items }
        val nodes = async { client.listNodes().items }
        val events = async { client.listEvents().items }
        val now = Instant.now()
        app.integrations.ready(client)
        val am = app.integrations.active(IntegrationKind.ALERTMANAGER)
        val alerts = async { am?.let { runCatching { Integrations.alerts(client, it).count { a -> !a.silenced } }.getOrNull() } }
        val argo =
          async {
            if (app.integrations.active(IntegrationKind.ARGO_CD) == null) emptyList()
            else
              runCatching { Integrations.argoApps(client) }.getOrDefault(emptyList())
                .filter { it.health == "Degraded" || it.health == "Missing" || it.sync == "OutOfSync" }
                .map { AttentionItem.GitOpsApp(it.metadata.name, it.metadata.namespace, it.sync, it.health) }
          }
        val ceph =
          async {
            if (app.integrations.active(IntegrationKind.ROOK_CEPH) == null) emptyList()
            else
              runCatching { Integrations.cephClusters(client) }.getOrDefault(emptyList())
                .filter { it.status.ceph.health != null && it.status.ceph.health != "HEALTH_OK" }
                .map { c -> AttentionItem.Storage(c.status.ceph.health!!, c.status.ceph.details.values.firstOrNull()?.message) }
          }
        val base = Attention.items(pods.await(), nodes.await(), now)
        val items = (base + ceph.await() + argo.await()).sortedBy { it.severity.ordinal }
        val firstFailing = items.filterIsInstance<AttentionItem.FailingWorkload>().firstOrNull()?.pods?.firstOrNull()
        val log =
          firstFailing?.let { p ->
            runCatching {
                val ns = p.metadata.namespace.orEmpty()
                val container = p.status.containerStatuses.maxByOrNull { it.restartCount }?.name
                lastLogLine(client, ns, p.metadata.name, container, previous = p.restarts > 0)
              }
              .getOrNull()
          }
        val hourAgo = now.minus(Duration.ofHours(1))
        val warnings = events.await().filter { it.isWarning && (it.lastSeen ?: Instant.MIN).isAfter(hourAgo) }
        val allPods = pods.await()
        val allNodes = nodes.await()
        NowUiState.Ready(
          cluster = name,
          server = server,
          items = items,
          firstFailureLog = log,
          summary =
            NowSummary(
              nodesReady = allNodes.count { it.isReady },
              nodes = allNodes.size,
              podsRunning = allPods.count { it.status.phase == "Running" || it.status.phase == "Succeeded" },
              pods = allPods.size,
              warningsLastHour = warnings.size,
              firingAlerts = alerts.await(),
            ),
          recent = EventFold.rows(warnings, warningsOnly = true, foldRepeats = true).take(3),
          checkedAt = now,
        )
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      NowUiState.Failed(name, server, e.message ?: e::class.simpleName.orEmpty())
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
