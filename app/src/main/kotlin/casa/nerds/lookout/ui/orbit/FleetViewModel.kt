package casa.nerds.lookout.ui.orbit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.FleetSummary
import casa.nerds.lookout.kube.NodeUsage
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.KubeSpanPeerSpec
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.ui.integrations.CephLine
import casa.nerds.lookout.ui.integrations.Views
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /** [pods] by the machine they run on, for rows painted after the pod list arrived. */
    val podsByMachine: Map<String, List<PodSummary>>? = null,
    val problem: String? = null,
    /** Whether a talosconfig is paired: Talos rows, the etcd card and links show. */
    val talos: Boolean = false,
    val etcd: EtcdLine? = null,
    /** Whether Rook Ceph is found and turned on for this cluster: the Ceph card shows. */
    val cephOn: Boolean = false,
    /** Null while the CephCluster is read, or when it has no health yet. */
    val ceph: CephLine? = null,
    val cephError: String? = null,
    /** Where machine usage was read, shown once under the list. */
    val usageSource: String? = null,
    /** The last usage read, by node name, for rows painted after it arrived. */
    val usageByNode: Map<String, NodeUsage> = emptyMap(),
  ) : FleetUiState {
    val summary: FleetSummary?
      get() = machines?.let { Fleet.summary(it, pods) }
  }
}

/**
 * The machines of the selected cluster: nodes paint the rows at once, the pod list fills the
 * counts, then the Talos API fills each row and the etcd card. Nodes and pods are the shared
 * lists; the Talos API is read only on open and on a pull, as it costs a call per machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetViewModel(private val app: LookoutApplication) : ViewModel() {

  private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

  /** What the screen last showed, under its cluster's key, for the moment it is shown again. */
  private var last: Pair<String, FleetUiState.Ready>? = null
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
            var current = last?.takeIf { it.first == cluster.key }?.second ?: FleetUiState.Ready(cluster.context)
            // Parts run on the main thread between suspensions, so updates never race.
            fun update(change: (FleetUiState.Ready) -> FleetUiState.Ready) {
              current = change(current)
              last = cluster.key to current
              trySend(current)
            }
            send(current)
            val data = app.data(cluster)
            follow(data, ::update)
            followCeph(data, ::update)
            followUsage(data, ::update)
            val followed = mutableListOf<Resource<*>>(data.nodes, data.pods, data.nodeUsage)
            val talos = data.hasTalos()
            update { it.copy(talos = talos, etcd = it.etcd.takeIf { talos }) }
            if (talos) followTalos(data, followed, ::update)
            while (true) {
              refreshRequests.receive()
              try {
                data.refresh(*(followed + listOfNotNull(data.cephClusters.takeIf { current.cephOn })).toTypedArray())
              } finally {
                // Also when another cluster is selected in the middle of the pull.
                _pulling.value = false
              }
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FleetUiState.Starting)

  /** Nodes paint the rows, pods fill their counts; rows keep what the Talos API told about them. */
  private fun CoroutineScope.follow(data: ClusterData, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    launch {
      combine(data.nodes.state, data.pods.state) { n, p -> n.error ?: p.error }.distinctUntilChanged().collect { e -> update { it.copy(problem = e) } }
    }
    launch {
      data.nodes.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { nodes ->
        val fresh = withContext(Dispatchers.Default) { Instant.now().let { now -> nodes.map { Fleet.machine(it, now) } } }
        update { s ->
          val before = s.machines.orEmpty().associateBy { it.name }
          val rows = fresh.map { m -> before[m.name]?.let { b -> m.copy(talosVersion = b.talosVersion, unhealthyServices = b.unhealthyServices, link = b.link, linkHandshake = b.linkHandshake, talosError = b.talosError) } ?: m }.map { m -> m.copy(usage = s.usageByNode[m.name]) }
          s.copy(machines = s.podsByMachine?.let { Fleet.withPods(rows, it) } ?: rows)
        }
      }
    }
    launch {
      data.pods.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { pods ->
        // Sorting a cluster's pods by machine is the long part: off the main thread.
        val byMachine = withContext(Dispatchers.Default) { Fleet.podsByMachine(pods) }
        update { s -> s.copy(pods = pods, podsByMachine = byMachine, machines = s.machines?.let { Fleet.withPods(it, byMachine) }) }
      }
    }
  }

  /** Each machine's CPU and memory in use; without a source the rows keep their capacity alone. */
  private fun CoroutineScope.followUsage(data: ClusterData, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    launch {
      data.nodeUsage.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { read ->
        update { s -> s.copy(machines = s.machines?.map { m -> m.copy(usage = read.byNode[m.name]) }, usageSource = read.source, usageByNode = read.byNode) }
      }
    }
  }

  /** Ceph health and fill for its card, read only while Rook Ceph is found and turned on. */
  private fun CoroutineScope.followCeph(data: ClusterData, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    launch {
      combine(app.integrations.found, app.integrations.disabled) { found, off -> found.orEmpty().any { it.kind == IntegrationKind.ROOK_CEPH && it.id !in off } }
        .distinctUntilChanged()
        .flatMapLatest { on -> if (on) data.cephClusters.state.map { true to it } else flowOf(false to null) }
        .collect { (on, read) -> update { it.copy(cephOn = on, ceph = read?.value?.let(Views::ceph), cephError = read?.error) } }
    }
  }

  /**
   * The Talos API fills the rows and the etcd card: KubeSpan links in one call, etcd through a
   * control plane, then one call per machine. Each is read again every few minutes while shown,
   * and on a pull, as they cost a call per machine. Adds what it follows to [followed].
   */
  private fun CoroutineScope.followTalos(data: ClusterData, followed: MutableList<Resource<*>>, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    val peers = data.read("talos|kubespan-peers", ClusterData.SLOW_POLL) { talosCall { talos().list(CosiType.KUBESPAN_PEERS, null).map { it.spec(KubeSpanPeerSpec.serializer()) } } }
    followed += peers
    launch {
      peers.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { list ->
        val byName = list.associateBy { it.label }
        update { s ->
          s.copy(machines = s.machines?.map { m -> byName[m.name]?.let { p -> m.copy(link = p.state, linkHandshake = p.lastHandshakeTime?.let { t -> runCatching { Instant.parse(t) }.getOrNull() }) } ?: m })
        }
      }
    }
    launch {
      // etcd answers through a control plane, known once the nodes are.
      val now = Instant.now()
      val cp = data.nodes.state.mapNotNull { it.value }.first().map { Fleet.machine(it, now) }.firstOrNull { it.controlPlane }?.address
      val etcd = data.etcdMembers(cp)
      followed += etcd
      etcd.state.collect { l ->
        if (l.value != null || l.error != null) update { it.copy(etcd = EtcdLine(l.value?.size, cp, l.error)) }
      }
    }
    launch {
      // One read per machine running Talos, started as machines appear.
      val started = mutableSetOf<String>()
      data.nodes.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { nodes ->
        val now = Instant.now()
        nodes.map { Fleet.machine(it, now) }.filter { it.runsTalos && started.add(it.address.orEmpty()) }.forEach { m ->
          val node = data.talosNode(m.address)
          followed += node
          launch {
            node.state.collect { l ->
              val info = l.value
              when {
                l.error != null -> change(update, m.name) { it.copy(talosError = l.error) }
                info != null -> {
                  val unhealthy = info.services.filter { it.healthy == false || it.state !in setOf("Running", "Finished") }.map { it.id }
                  change(update, m.name) { it.copy(talosVersion = info.version, unhealthyServices = unhealthy, talosError = null) }
                }
              }
            }
          }
        }
      }
    }
  }

  private fun change(update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit, name: String, f: (FleetMachine) -> FleetMachine) =
    update { s -> s.copy(machines = s.machines?.map { if (it.name == name) f(it) else it }) }
}
