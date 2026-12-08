package casa.nerds.lookout.ui.orbit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetGrouping
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.Fold
import casa.nerds.lookout.store.MachinesView
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import casa.nerds.lookout.kube.FleetSummary
import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.kube.NodeUsage
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.KubeSpanPeerSpec
import casa.nerds.lookout.talos.MachineHealth
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface FleetUiState {
  data object Starting : FleetUiState

  data object NoCluster : FleetUiState

  data class Ready(
    val cluster: String,
    /** Null until the node list answered once. */
    val machines: List<FleetMachine>? = null,
    /** The pods by the machine they run on, for rows painted after the pod list arrived. */
    val podsByMachine: Map<String, List<PodSummary>>? = null,
    val problem: ReadFailure? = null,
    /** Whether a talosconfig is paired: Talos rows and links show. */
    val talos: Boolean = false,
    /** Where machine usage was read, shown once under the list. */
    val usageSource: String? = null,
    /** The last usage read, by node name, for rows painted after it arrived. */
    val usageByNode: Map<String, NodeUsage> = emptyMap(),
    /** The API server's version, which the kubelets are held against; null until read. */
    val apiServer: String? = null,
    /** What the health rules found about the fleet as a whole; a machine's own findings are on its row. */
    val findings: List<FleetFinding> = emptyList(),
    /** The credentials may not list nodes: the screen says so in place of the machines. */
    val noNodeAccess: Boolean = false,
    /** How the person looks at the machines of this cluster. */
    val view: MachinesView = MachinesView(),
    /** The groups the person folded or unfolded, by the key of each; the others fold by themselves (`FleetLayout.fold`). */
    val folds: Map<String, Fold> = emptyMap(),
    /** What the Talos API told about each machine, by name: it may answer before the node list made the rows. */
    val talosByMachine: Map<String, FleetTalos> = emptyMap(),
  ) : FleetUiState {
    val summary: FleetSummary?
      get() = machines?.let(Fleet::summary)

    /** The rows made anew from the node list, with what was read of each machine so far. */
    fun withRows(fresh: List<FleetMachine>): Ready {
      val rows = fresh.map { m -> (talosByMachine[m.name]?.let(m::told) ?: m).copy(usage = usageByNode[m.name]) }
      return copy(machines = podsByMachine?.let { Fleet.withPods(rows, it) } ?: rows)
    }

    /** What the Talos API told about the machine [name], changed by [change]: on its row, and kept for the rows made later. */
    fun withTalos(name: String, change: (FleetTalos) -> FleetTalos): Ready {
      val told = change(talosByMachine[name] ?: FleetTalos())
      return copy(talosByMachine = talosByMachine + (name to told), machines = machines?.map { if (it.name == name) it.told(told) else it })
    }
  }
}

/** What the Talos API told about one machine: its version, services, load and health, and its KubeSpan link. */
data class FleetTalos(
  val version: String? = null,
  val unhealthyServices: List<String> = emptyList(),
  /** Why the Talos API did not answer; null while it answers. */
  val error: Txt? = null,
  val load1: Double? = null,
  val cpus: Int = 0,
  val health: MachineHealth? = null,
  val link: String? = null,
  val linkHandshake: Instant? = null,
)

private fun FleetMachine.told(t: FleetTalos) =
  copy(talosVersion = t.version, unhealthyServices = t.unhealthyServices, talosError = t.error, load1 = t.load1, cpus = t.cpus, health = t.health, link = t.link, linkHandshake = t.linkHandshake)

/**
 * The machines of the selected cluster: nodes paint the rows at once, the pod list fills the
 * counts, then the Talos API fills each row. Nodes and pods are the shared
 * lists; the Talos API is read only on open and on a pull, as it costs a call per machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetViewModel(private val app: LookoutApplication) : ViewModel() {

  private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

  /** What the screen last showed, under its cluster's key, for the moment it is shown again. */
  private var last: Pair<String, FleetUiState.Ready>? = null
  private val _pulling = MutableStateFlow(false)
  val pulling: StateFlow<Boolean> = _pulling.asStateFlow()

  /** The cluster shown, for what the person changes about its view. */
  private var shown: String? = null
  private val folds = MutableStateFlow<Map<String, Fold>>(emptyMap())

  /** Groups the machines of the cluster shown by [grouping] from now on; what was folded is of the grouping before. */
  fun group(grouping: FleetGrouping) {
    val cluster = shown ?: return
    folds.value = emptyMap()
    app.machinesViews.change(cluster) { it.copy(grouping = grouping) }
  }

  /** Draws the machines of the cluster shown as a grid of cells, or back as rows. */
  fun grid(on: Boolean) {
    val cluster = shown ?: return
    folds.value = emptyMap()
    app.machinesViews.change(cluster) { it.copy(grid = on) }
  }

  /** Shows [fold] of the group [key] until the grouping changes; null lets it fold by itself again. */
  fun fold(key: String, fold: Fold?) {
    folds.value = if (fold == null) folds.value - key else folds.value + (key to fold)
  }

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
              current = change(current).let { s ->
                val machines = s.machines ?: return@let s
                val (rows, fleet) = Fleet.withFindings(machines, s.apiServer)
                s.copy(machines = rows, findings = fleet)
              }
              last = cluster.key to current
              trySend(current)
            }
            send(current)
            shown = cluster.key
            folds.value = emptyMap()
            launch { app.machinesViews.views.map { it[cluster.key] ?: MachinesView() }.distinctUntilChanged().collect { v -> update { it.copy(view = v) } } }
            launch { folds.collect { f -> update { it.copy(folds = f) } } }
            val data = app.data(cluster)
            val poolLabel = app.machinesViews.views.map { it[cluster.key]?.poolLabel }.distinctUntilChanged()
            follow(data, poolLabel, ::update)
            followUsage(data, ::update)
            launch { data.version.state.mapNotNull { it.value }.distinctUntilChanged().collect { v -> update { it.copy(apiServer = v) } } }
            val followed = mutableListOf<Resource<*>>(data.nodes, data.pods, data.nodeUsage)
            val talos = data.hasTalos()
            update { it.copy(talos = talos) }
            if (talos) followTalos(data, followed, ::update)
            while (true) {
              refreshRequests.receive()
              try {
                data.refresh(*followed.toTypedArray())
              } finally {
                // Also when another cluster is selected in the middle of the pull.
                _pulling.value = false
              }
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FleetUiState.Starting)

  /** Nodes paint the rows, pods fill their counts; rows keep what the Talos API told about them. */
  private fun CoroutineScope.follow(data: ClusterData, poolLabel: Flow<String?>, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    launch {
      combine(data.nodes.state, data.pods.state) { n, p -> n.error ?: p.error }.distinctUntilChanged().collect { e -> update { it.copy(problem = e) } }
    }
    launch { data.access.state.mapNotNull { it.value }.distinctUntilChanged().collect { access -> update { it.copy(noNodeAccess = !access.nodes) } } }
    launch {
      data.nodes.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.combine(poolLabel) { nodes, label -> nodes to label }.collect { (nodes, label) ->
        val fresh = withContext(Dispatchers.Default) { Fleet.machines(nodes, Instant.now(), label) }
        update { it.withRows(fresh) }
      }
    }
    launch {
      data.pods.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { pods ->
        // Sorting a cluster's pods by machine is the long part: off the main thread.
        val byMachine = withContext(Dispatchers.Default) { Fleet.podsByMachine(pods) }
        update { s -> s.copy(podsByMachine = byMachine, machines = s.machines?.let { Fleet.withPods(it, byMachine) }) }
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

  /**
   * The Talos API fills the rows: KubeSpan links in one call, then one call per machine. Each is
   * read again every few minutes while shown, and on a pull, as they cost a call per machine.
   * Adds what it follows to [followed].
   */
  private fun CoroutineScope.followTalos(data: ClusterData, followed: MutableList<Resource<*>>, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    val peers = data.read("talos|kubespan-peers", ClusterData.SLOW_POLL) { talosCall { talos().list(CosiType.KUBESPAN_PEERS, null).map { it.spec(KubeSpanPeerSpec.serializer()) } } }
    followed += peers
    launch {
      peers.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { list ->
        val byName = list.associateBy { it.label }
        update { s ->
          byName.entries.fold(s) { acc, (name, p) -> acc.withTalos(name) { it.copy(link = p.state, linkHandshake = p.lastHandshakeTime?.let { t -> runCatching { Instant.parse(t) }.getOrNull() }) } }
        }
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
          val health = data.talosHealth(m.address)
          followed += health
          launch { health.state.mapNotNull { it.value }.distinctUntilChanged().collect { h -> update { s -> s.withTalos(m.name) { it.copy(health = h) } } } }
          launch {
            node.state.collect { l ->
              val info = l.value
              when {
                // Silent, or answering and refusing (a certificate, a role): the row says which.
                l.error != null -> update { s -> s.withTalos(m.name) { it.copy(error = if (l.error.kind in SILENT) txt(R.string.fleet_talos_silent) else l.error.sentence) } }
                info != null -> update { s -> s.withTalos(m.name) { it.copy(version = info.version, unhealthyServices = info.unhealthyServices, error = null, load1 = info.load1, cpus = info.cpus) } }
              }
            }
          }
        }
      }
    }
  }
}

/** The kinds of failure where the Talos API is silent, as a machine's row says it; in the others it answered and refused. */
private val SILENT = setOf(FailureKind.OFFLINE, FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER, FailureKind.SERVER, FailureKind.OTHER)
