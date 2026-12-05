package casa.nerds.lookout.ui.orbit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.FleetSummary
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.KubeSpanPeerSpec
import casa.nerds.lookout.talos.TalosClient
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** etcd as the card at the top of the tab tells it: members, and the control plane asked. */
data class EtcdLine(val members: Int?, val node: String?, val error: String?)

sealed interface FleetUiState {
  data object Starting : FleetUiState

  data object NoCluster : FleetUiState

  data class Ready(
    val cluster: String,
    /** Null until the node list answered once. */
    val machines: List<FleetMachine>? = null,
    val pods: List<PodSummary>? = null,
    val problem: String? = null,
    /** Whether a talosconfig is paired: Talos rows, the etcd card and links show. */
    val talos: Boolean = false,
    val etcd: EtcdLine? = null,
  ) : FleetUiState {
    val summary: FleetSummary?
      get() = machines?.let { Fleet.summary(it, pods) }
  }
}

/**
 * The machines of the selected cluster: nodes paint the rows at once, the pod list fills the
 * counts, then the Talos API fills each row and the etcd card. Kubernetes is read again every
 * 30 s; the Talos API only on open and on a pull, as it costs a call per machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetViewModel(private val app: LookoutApplication) : ViewModel() {

  private val refreshRequests = Channel<Unit>(Channel.CONFLATED)
  private val _pulling = MutableStateFlow(false)
  val pulling: StateFlow<Boolean> = _pulling.asStateFlow()

  fun refresh() {
    _pulling.value = true
    refreshRequests.trySend(Unit)
  }

  val state: StateFlow<FleetUiState> =
    app.clusters.selected
      .flatMapLatest { cluster ->
        if (cluster == null) flow { app.clusters.awaitLoaded(); emit(FleetUiState.NoCluster) }
        else
          channelFlow {
            val cacheKey = "${cluster.key}|fleet"
            val cached = app.screens.get<FleetUiState.Ready>(cacheKey)
            var current = cached?.first ?: FleetUiState.Ready(cluster.context)
            // Parts run on the main thread between suspensions, so updates never race.
            fun update(change: (FleetUiState.Ready) -> FleetUiState.Ready) {
              current = change(current)
              app.screens.put(cacheKey, current)
              trySend(current)
            }
            send(current)
            var wait = cached?.let { (POLL - it.second).coerceAtLeast(0) } ?: 0
            var withTalos = true
            while (true) {
              val pulled = withTimeoutOrNull(wait) { refreshRequests.receive() } != null
              poll(withTalos || pulled, { current }, ::update)
              _pulling.value = false
              withTalos = false
              wait = POLL
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FleetUiState.Starting)

  private suspend fun poll(talos: Boolean, current: () -> FleetUiState.Ready, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    val client = app.currentKube()?.second ?: return
    coroutineScope {
      val podsCall = async { runCatching { client.podSummaries() } }
      val nodes = runCatching { client.listNodes().items }.getOrElse { e ->
        update { it.copy(problem = e.message ?: e::class.simpleName) }
        return@coroutineScope
      }
      val now = Instant.now()
      // New node rows keep what the Talos API told about them until it answers again.
      update { s ->
        val before = s.machines.orEmpty().associateBy { it.name }
        val rows = nodes.map { n -> Fleet.machine(n, now).let { m -> before[m.name]?.let { b -> m.copy(pods = b.pods, failing = b.failing, pending = b.pending, degraded = b.degraded, troubled = b.troubled, talosVersion = b.talosVersion, unhealthyServices = b.unhealthyServices, link = b.link, linkHandshake = b.linkHandshake, talosError = b.talosError) } ?: m } }
        s.copy(machines = rows, problem = null)
      }
      launch {
        val pods = podsCall.await().getOrNull() ?: return@launch
        update { s -> s.copy(pods = pods, machines = s.machines?.map { Fleet.withPods(it, pods) }) }
      }
      if (talos) launch { talos(current, update) }
    }
  }

  private suspend fun talos(current: () -> FleetUiState.Ready, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    val context = app.currentTalosContext()
    if (context == null) {
      update { it.copy(talos = false, etcd = null) }
      return
    }
    update { it.copy(talos = true) }
    val talos = TalosClient(context)
    fun change(name: String, f: (FleetMachine) -> FleetMachine) = update { s -> s.copy(machines = s.machines?.map { if (it.name == name) f(it) else it }) }
    coroutineScope {
      // KubeSpan peers as the endpoint machine sees them: one call for every link.
      launch {
        val peers = runCatching { withTimeout(TIMEOUT) { talos.list(CosiType.KUBESPAN_PEERS, null).map { it.spec(KubeSpanPeerSpec.serializer()) } } }.getOrNull() ?: return@launch
        val byName = peers.associateBy { it.label }
        update { s ->
          s.copy(machines = s.machines?.map { m -> byName[m.name]?.let { p -> m.copy(link = p.state, linkHandshake = p.lastHandshakeTime?.let { t -> runCatching { Instant.parse(t) }.getOrNull() }) } ?: m })
        }
      }
      launch {
        val cp = current().machines?.firstOrNull { it.controlPlane }?.address
        val etcd = runCatching { withTimeout(TIMEOUT) { talos.etcdMembers(cp) } }
        update { it.copy(etcd = EtcdLine(etcd.getOrNull()?.size, cp, etcd.exceptionOrNull()?.let { e -> if (e is TimeoutCancellationException) "no answer in ${TIMEOUT / 1000} s" else e.message ?: e::class.simpleName })) }
      }
      current().machines.orEmpty().filter { it.runsTalos }.map { m ->
        async {
          runCatching { withTimeout(TIMEOUT) { talos.node(m.address) } }
            .onSuccess { info ->
              val unhealthy = info.services.filter { it.healthy == false || it.state !in setOf("Running", "Finished") }.map { it.id }
              change(m.name) { it.copy(talosVersion = info.version, unhealthyServices = unhealthy, talosError = null) }
            }
            .onFailure { e -> change(m.name) { it.copy(talosError = talosProblem(e)) } }
        }
      }.awaitAll()
    }
  }

  /** A failed Talos call in a few words: gRPC dial errors are long and say little more. */
  private fun talosProblem(e: Throwable): String {
    val m = e.message.orEmpty()
    return when {
      e is TimeoutCancellationException -> "Talos API: no answer in ${TIMEOUT / 1000} s"
      "i/o timeout" in m -> "Talos API unreachable (i/o timeout)"
      "connection refused" in m -> "Talos API unreachable (connection refused)"
      "no route to host" in m -> "Talos API unreachable (no route to host)"
      else -> "Talos API: ${m.substringAfterLast("desc = ").trim('"', ' ').ifEmpty { "unreachable" }.take(120)}"
    }
  }

  private companion object {
    const val POLL = 30_000L
    const val TIMEOUT = 10_000L
  }
}
