package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.RoleRefusal
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.integrations.Firing
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import kotlinx.coroutines.flow.filterNotNull
import casa.nerds.lookout.data.unread
import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.ui.components.pageScope
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.data.refused
import casa.nerds.lookout.kube.DiskFill
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetGrouping
import casa.nerds.lookout.kube.FleetLayoutChoice
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.Fold
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.store.MachinesView
import casa.nerds.lookout.ui.now.NowRefusals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import casa.nerds.lookout.kube.FleetSummary
import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.kube.NodeUsages
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.MachineUse
import casa.nerds.lookout.kube.NodeDisks
import casa.nerds.lookout.kube.VolumeUse
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.KubeSpanPeerSpec
import casa.nerds.lookout.talos.MachineHealth
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.FleetSubject
import casa.nerds.lookout.talos.FindingLevel
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.talos.RosterMachine
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.runningFold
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
    /** The key of the cluster the machines are of: for a moment after a switch, the one before. */
    val key: String,
    /** Null until the node list answered once. */
    val machines: List<FleetMachine>? = null,
    /** The pods by the machine they run on, for rows painted after the pod list arrived. */
    val podsByMachine: Map<String, List<PodSummary>>? = null,
    val problem: ReadFailure? = null,
    /** When the machines shown were read, while [problem] keeps them from being read again (epoch milliseconds). */
    val problemSince: Long? = null,
    /** Whether a talosconfig is paired: Talos rows and links show. */
    val talos: Boolean = false,
    /** The last usage read, by node name with where each was read (shown once under the list), for rows painted after it arrived. */
    val usage: NodeUsages? = null,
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
    /** The machines on their way back from a reboot asked here, as [ClusterData.rebooting] has them: kept for the rows made later. */
    val reboots: Map<String, Long> = emptyMap(),
    /** The machines from the Talos API alone, while the node list cannot be read and a talosconfig is paired; null otherwise. */
    val alone: List<TalosAlone>? = null,
    /** The node list failed with nothing read: there is no row to wait for. */
    val nodesUnread: Boolean = false,
    /** The node list failed and its rows are only those held from an earlier run (on disk since a cold start). */
    val nodesHeld: Boolean = false,
    /** The pod list failed: the rows are ranked without their pods. */
    val podsFailed: Boolean = false,
    /** Whether [talos] was looked up: until then the rows cannot tell a Talos machine's page from a node's. */
    val talosKnown: Boolean = false,
    /** The list turned to the Talos API alone and its roster has not answered or failed yet. */
    val aloneReading: Boolean = false,
    /** The Talos API of a machine took longer than [TALOS_WAIT_MS] after the nodes answered: the list names one from what it knows. */
    val talosWaited: Boolean = false,
    /** The critical alerts about machines that each source of alerts tells ([Firing.machines]), for rows painted after they arrived. */
    val alerts: Map<IntegrationKind, Map<String, List<String>>> = emptyMap(),
    /** When each machine last started, as its kubelet told, by its name, for rows painted after it arrived. */
    val starts: Map<String, Instant> = emptyMap(),
    /** The disks Now tells of, as their kubelets told, by the name of the machine, for rows painted after they arrived. */
    val disks: Map<String, DiskFill> = emptyMap(),
  ) : FleetUiState {
    /** What stands in place of the machines, or over those the Talos API tells, when the credentials may not list the nodes. */
    val nodesRefused: Notice?
      get() = if (noNodeAccess) FailureKind.FORBIDDEN.toNotice().copy(body = RoleRefusal.list(Listed.NODES), scope = if (aloneShown == null) Scope.PAGE else Scope.SECTION) else null

    val summary: FleetSummary?
      get() = machines?.let(Fleet::summary)

    /** The rows made anew from the node list, with what was read of each machine so far. */
    fun withRows(fresh: List<FleetMachine>): Ready {
      val rows = fresh.map { m -> (talosByMachine[m.name]?.let(m::told) ?: m).copy(usage = usage?.byNode?.get(m.name)).measured(this).alerted(alerts.values) }
      return copy(machines = Fleet.withReboots(podsByMachine?.let { Fleet.withPods(rows, it) } ?: rows, reboots))
    }

    /** The machines on their way back from a reboot asked here, on their rows and kept for the rows made later. */
    fun withReboots(reboots: Map<String, Long>): Ready = copy(reboots = reboots, machines = machines?.let { Fleet.withReboots(it, reboots) }, alone = alone?.map { it.rebooted(reboots) })

    /** The critical alerts about each machine that [source] tells, [byHost], on its row and kept for the rows made later. */
    fun withAlerts(source: IntegrationKind, byHost: Map<String, List<String>>): Ready = (alerts + (source to byHost)).let { all -> copy(alerts = all, machines = machines?.map { it.alerted(all.values) }) }

    /** When each machine last started and how full its disk is at [now], as its kubelet told in [use], on its row and kept for the rows made later. */
    fun withKubelets(use: VolumeUse, now: Instant): Ready {
      val told = copy(starts = use.starts, disks = use.disks.mapNotNull { (node, disks) -> disks.toldAt(now)?.let { node to it } }.toMap())
      return told.copy(machines = machines?.map { it.measured(told) })
    }

    /** The machines of [roster], each keeping what its Talos API told so far. */
    fun withRoster(roster: List<RosterMachine>): Ready {
      val before = alone.orEmpty().associateBy { it.machine.address }
      return copy(alone = roster.map { m -> (before[m.address]?.copy(machine = m) ?: TalosAlone(m)).rebooted(reboots) })
    }

    /** What the Talos API told about the machine at [address] of [alone], changed by [change]. */
    fun withAlone(address: String, change: (FleetTalos) -> FleetTalos): Ready = copy(alone = alone?.map { if (it.machine.address == address) it.copy(talos = change(it.talos)) else it })

    /** What the Talos API told about the machine [name], changed by [change]: on its row, and kept for the rows made later. */
    fun withTalos(name: String, change: (FleetTalos) -> FleetTalos): Ready {
      val told = change(talosByMachine[name] ?: FleetTalos())
      return copy(talosByMachine = talosByMachine + (name to told)).let { s -> s.copy(machines = machines?.map { if (it.name == name) it.told(told).measured(s) else it }) }
    }

    /** The rows without what the Talos API told, once no talosconfig is paired. */
    fun withoutTalos(): Ready = talosByMachine.keys.fold(this) { s, name -> s.withTalos(name) { FleetTalos() } }.copy(talosByMachine = emptyMap())

    /** The machines from the Talos API alone the list shows: while it shows no Node, or only Nodes held from an earlier run, which the live roster beats. */
    val aloneShown: List<TalosAlone>?
      get() = alone?.takeIf { machines.isNullOrEmpty() || nodesHeld }

    /**
     * Whether what ranks the Nodes is known: their pods (or why they are not), and with a
     * talosconfig what the Talos API of each that runs Talos answered or why it failed, or
     * [talosWaited]. Until then the first named would keep its place beside the list once
     * another said it needs a look. A machine's health and KubeSpan link are not waited for.
     */
    private val nodesTold: Boolean
      get() =
        (podsByMachine != null || podsFailed) &&
          (!talos || talosWaited || machines.orEmpty().all { !it.runsTalos || it.address == null || it.talosVersion != null || it.talosError != null })

    /** Whether the list read enough to name the page beside it, or else to give the pane to the cluster's page. */
    val restSettled: Boolean
      get() = talosKnown && !aloneReading && (machines != null || nodesUnread || noNodeAccess) && (aloneShown?.all { it.told } ?: nodesTold)

    /**
     * The pages of the machines the list offers at rest beside it, the one that most needs a look
     * first: from the Talos API alone while the list shows it, else from the Nodes once
     * [nodesTold]; none before.
     */
    fun restRows(): List<MachineKey> {
      if (!talosKnown) return emptyList()
      aloneShown?.let { alone -> return TalosAlone.worstFirst(alone).map { MachineKey(it.machine.address, it.name) } }
      if (!nodesTold) return emptyList()
      return machines?.let(Fleet::worstFirst)?.map { MachineKey(it.address.takeIf { _ -> talos && it.runsTalos }, it.name) }.orEmpty()
    }
  }
}

/** What the Talos API told about one machine: its version, services, load and health, and its KubeSpan link. */
data class FleetTalos(
  val hostname: String? = null,
  /** Whether it runs etcd, which Talos does on control planes only; null until read. */
  val runsEtcd: Boolean? = null,
  val version: String? = null,
  val unhealthyServices: List<String> = emptyList(),
  /** Why the Talos API did not answer; null while it answers. */
  val error: Txt? = null,
  val load1: Double? = null,
  val cpus: Int = 0,
  val started: Instant? = null,
  val health: MachineHealth? = null,
  val link: String? = null,
  val linkHandshake: Instant? = null,
)

/** A machine known from the Talos API alone: what the roster tells of it, what its own API told, what the fleet's health rules found, and when a reboot was sent to it from here while it is on its way back. */
data class TalosAlone(val machine: RosterMachine, val talos: FleetTalos = FleetTalos(), val findings: List<FleetFinding> = emptyList(), val rebooting: Instant? = null) {
  val name: String
    get() = machine.hostname ?: talos.hostname ?: machine.address

  val controlPlane: Boolean?
    get() = machine.controlPlane ?: talos.runsEtcd

  /** Whether it needs a look: silent, or with something the Talos API or the health rules flag; not while it reboots, asked here. */
  val trouble: Boolean
    get() = rebooting == null && (talos.error != null || talos.unhealthyServices.isNotEmpty() || (machine.etcdMember == false && controlPlane == true) || findings.any { it.level == FindingLevel.WARN } || LoadLevel.of(talos.load1, talos.cpus) != LoadLevel.OK)

  /** As the fleet's health rules read a machine; it has no kubelet to tell of. */
  fun subject() = FleetSubject(name, machine.address, talos.version, "", talos.health)

  /** Itself, on its way back from a reboot asked here when [reboots] has its address. */
  fun rebooted(reboots: Map<String, Long>) = copy(rebooting = reboots[machine.address]?.let(Instant::ofEpochMilli))

  /** Whether its own Talos API answered or failed: until then nothing says whether it needs a look. */
  val told: Boolean
    get() = talos.version != null || talos.error != null

  companion object {
    /**
     * [machines], the one that most needs a look first, as [casa.nerds.lookout.kube.Fleet.worstFirst] orders nodes: the
     * ones whose Talos API failed, then the others in trouble, control planes, then by name. None while a machine was not told yet: the
     * first named would keep its place beside the list once the others said they need a look.
     */
    fun worstFirst(machines: List<TalosAlone>): List<TalosAlone> = if (machines.all { it.told }) machines.sortedWith(WORST_FIRST) else emptyList()

    private val WORST_FIRST = compareByDescending<TalosAlone> { it.talos.error != null && it.rebooting == null }.thenByDescending { it.trouble }.thenByDescending { it.controlPlane == true }.thenBy { it.name }
  }
}

private fun FleetMachine.alerted(alerts: Collection<Map<String, List<String>>>) = copy(criticalAlerts = alerts.flatMap { byHost -> setOfNotNull(name, address).flatMap { byHost[it].orEmpty() } }.distinct())

private fun FleetMachine.told(t: FleetTalos) =
  copy(talosVersion = t.version, unhealthyServices = t.unhealthyServices, talosError = t.error, load1 = t.load1, cpus = t.cpus, health = t.health, link = t.link, linkHandshake = t.linkHandshake)

/** How long the answer of a kubelet tells a disk on a row: two polls of the read. */
private const val DISK_HOLD_MS = 2 * ClusterData.SLOW_POLL

/**
 * What the kubelets told in the last of [reads], which no poll here renews: it costs a call per
 * machine. A disk told there may have room again, so the kubelet of its machine alone is
 * followed ([follow]), and the disk left out while it fails or its last answer is [DISK_HOLD_MS] old.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun kubeletsTold(reads: StateFlow<Loaded<VolumeUse>>, clock: () -> Long = System::currentTimeMillis, follow: (String) -> Flow<Loaded<MachineUse>>): Flow<VolumeUse> =
  reads.mapNotNull { read -> read.value?.let { read.fetchedAt to it } }.distinctUntilChangedBy { it.first }.flatMapLatest { (at, use) ->
    val told = use.disks.filterValues { it.toldAt(Instant.ofEpochMilli(clock())) != null }
    if (told.isEmpty()) return@flatMapLatest flowOf(use)
    val now = told.map { (node, disks) -> follow(node).map { node to disksOf(it, disks, at, clock()) }.distinctUntilChanged() }
    combine(now) { of -> use.copy(disks = use.disks - told.keys + of.mapNotNull { (node, disks) -> disks?.let { node to it } }) }
  }

/** The disks of a machine from the later of [read] and [told], which was read [at]; null once that is too old at [now], or while [read] fails. */
private fun disksOf(read: Loaded<MachineUse>, told: NodeDisks, at: Long, now: Long): NodeDisks? {
  val own = read.value?.takeIf { read.fetchedAt >= at }
  val fresh = read.error == null && now - (if (own == null) at else read.fetchedAt) < DISK_HOLD_MS
  return (if (own == null) told else own.disks)?.takeIf { fresh }?.copy(pressed = told.pressed)
}

/** With its start and its disk as [s] has them: the start from its Talos API, which reads it live, else from its kubelet. */
private fun FleetMachine.measured(s: FleetUiState.Ready) = copy(started = s.talosByMachine[name]?.started ?: s.starts[name]).withDisk(s.disks[name])

/**
 * The machines of the selected cluster: nodes paint the rows at once, the pod list fills the
 * counts, then the Talos API fills each row. Nodes and pods are the shared
 * lists; the Talos API is read only on open and on a pull, as it costs a call per machine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FleetViewModel(private val app: LookoutApplication, page: PageReads?) : ViewModel(pageScope(page)) {

  private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

  /** What the screen last showed, under its cluster's key and [ClusterData.generation], for the moment it is shown again: never after a cleared cache (another Act as identity). */
  private var last: Pair<String, FleetUiState.Ready>? = null

  /** The cluster shown, for what the person changes about its view. */
  private var shown: String? = null
  private val folds = MutableStateFlow<Map<String, Fold>>(emptyMap())

  /** Groups the machines of the cluster shown by [grouping] from now on; what was folded is of the grouping before. */
  fun group(grouping: FleetGrouping) {
    val cluster = shown ?: return
    folds.value = emptyMap()
    app.machinesViews.change(cluster) { it.copy(grouping = grouping) }
  }

  /** Draws the machines of the cluster shown as [layout] from now on: automatic lets their number choose again. */
  fun layout(layout: FleetLayoutChoice) {
    val cluster = shown ?: return
    folds.value = emptyMap()
    app.machinesViews.change(cluster) { it.withLayout(layout) }
  }

  /** Shows [fold] of the group [key] until the grouping changes; null lets it fold by itself again. */
  fun fold(key: String, fold: Fold?) {
    folds.value = if (fold == null) folds.value - key else folds.value + (key to fold)
  }

  fun refresh() {
    refreshRequests.trySend(Unit)
  }

  val state: StateFlow<FleetUiState> =
    app.clusters.selected
      .flatMapLatest { cluster -> if (cluster == null) flowOf(null to 0) else app.data(cluster).let { data -> combine(data.generation, changes(data.talosPaired)) { generation, _ -> cluster to generation } } }
      .flatMapLatest { (cluster, generation) ->
        if (cluster == null) flow { app.clusters.awaitLoaded(); emit(FleetUiState.NoCluster) }
        else
          channelFlow {
            // The talosconfig may have been paired or removed since: it is looked up again before a page is named beside the list.
            val held = "${cluster.key}#$generation"
            var current = last?.takeIf { it.first == held }?.second?.copy(talosKnown = false) ?: FleetUiState.Ready(cluster.context, cluster.key)
            // Parts run on the main thread between suspensions, so updates never race.
            fun update(change: (FleetUiState.Ready) -> FleetUiState.Ready) {
              current = change(current).let { s ->
                // The findings follow the rows shown: the Talos roster when it stands for the nodes.
                s.aloneShown?.let { return@let withAloneFindings(s, it) }
                val machines = s.machines ?: return@let s
                val (rows, fleet) = Fleet.withFindings(machines, s.apiServer, Instant.now())
                s.copy(machines = rows, findings = fleet)
              }
              last = held to current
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
            launch { data.rebooting.collect { reboots -> update { it.withReboots(reboots) } } }
            // Now asks every kubelet: the list takes what the last answers told, and asks only those whose disk a row tells.
            launch { kubeletsTold(data.volumeUse.last) { data.machineUse(it).state }.collect { use -> update { it.withKubelets(use, Instant.now()) } } }
            val followed = mutableListOf<Resource<*>>(data.nodes, data.pods, data.nodeUsage)
            followAlerts(data, followed, ::update)
            val talos = data.hasTalos()
            // Nodes already unread or refused turn the list to the Talos API alone: it reads its roster from the start.
            val aloneNow = talos && (data.nodes.state.value.unread || data.access.state.value.value?.nodes == false)
            if (!talos) update { it.withoutTalos() }
            update { it.copy(talos = talos, talosKnown = true, aloneReading = aloneNow || (talos && it.aloneReading), alone = it.alone.takeIf { talos }) }
            if (talos) {
              followTalos(data, followed, ::update)
              followAlone(data, followed, ::update)
              // A silent Talos API takes its whole timeout per machine, a few at a time: the pane beside waits that long at most.
              launch {
                data.nodes.state.first { it.value != null }
                delay(TALOS_WAIT_MS)
                update { it.copy(talosWaited = true) }
              }
            }
            while (true) {
              refreshRequests.receive()
              val disks = current.machines.orEmpty().filter { it.disk != null }.map { data.machineUse(it.name) }
              data.refresh(*(followed + disks).toTypedArray())
            }
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FleetUiState.Starting)

  /** Emits at once, then each time [paired] turns to another value: the list starts over with the Talos API, or without it. */
  private fun changes(paired: Flow<Boolean>): Flow<Int> = paired.drop(1).runningFold(0) { n, _ -> n + 1 }

  /** Nodes paint the rows, pods fill their counts; rows keep what the Talos API told about them. */
  private fun CoroutineScope.follow(data: ClusterData, poolLabel: Flow<String?>, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    launch {
      combine(data.nodes.state, data.pods.state) { n, p -> Failures(NowRefusals.problem(n, p), NowRefusals.problemSince(n, p), n.value == null && n.error != null && !n.refused, p.error != null && !p.refused, n.held && n.error != null) }
        .distinctUntilChanged()
        .collect { f -> update { it.copy(problem = f.problem, problemSince = f.since.takeIf { f.problem != null }, nodesUnread = f.nodesUnread, podsFailed = f.podsFailed, nodesHeld = f.nodesHeld) } }
    }
    launch { data.access.state.mapNotNull { it.value }.distinctUntilChanged().collect { access -> update { it.copy(noNodeAccess = !access.nodes) } } }
    launch {
      // Whether the cluster holds kubeadm's ConfigMap names how nodes that tell nothing else were installed.
      val kubeadm = data.kubeadm().state.map { it.value }.distinctUntilChanged()
      data.nodes.state.mapNotNull { NowRefusals.listed(it) }.distinctUntilChanged { a, b -> a === b }.combine(poolLabel) { nodes, label -> nodes to label }.combine(kubeadm) { (nodes, label), k -> Triple(nodes, label, k) }.collect { (nodes, label, k) ->
        val fresh = withContext(Dispatchers.Default) { Fleet.machines(nodes, Instant.now(), label, k) }
        update { it.withRows(fresh) }
      }
    }
    launch {
      data.pods.state.mapNotNull { NowRefusals.listed(it) }.distinctUntilChanged { a, b -> a === b }.collect { pods ->
        // Sorting a cluster's pods by machine is the long part: off the main thread.
        val byMachine = withContext(Dispatchers.Default) { Fleet.podsByMachine(pods) }
        update { s -> s.copy(podsByMachine = byMachine, machines = s.machines?.let { Fleet.withPods(it, byMachine) }) }
      }
    }
  }

  /** The critical alerts about the machines while what tells of alerts is found and turned on; none once it is turned off. Adds what it follows to [followed]. */
  private fun CoroutineScope.followAlerts(data: ClusterData, followed: MutableList<Resource<*>>, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    for (module in IntegrationModules.alerting) launch {
      val read = data.moduleTrouble.getValue(module.kind)
      combine(app.integrations.found, app.integrations.disabled) { found, disabled -> found?.any { it.kind in module.kinds && it.id !in disabled } }
        .filterNotNull()
        .distinctUntilChanged()
        .collectLatest { inUse ->
          followed -= read
          if (!inUse) return@collectLatest update { it.withAlerts(module.kind, emptyMap()) }
          followed += read
          read.state.mapNotNull { it.value?.firing?.machines }.distinctUntilChanged().collect { byHost -> update { it.withAlerts(module.kind, byHost) } }
        }
    }
  }

  /** Each machine's CPU and memory in use; without a source the rows keep their capacity alone. */
  private fun CoroutineScope.followUsage(data: ClusterData, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    launch {
      data.nodeUsage.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { read ->
        update { s -> s.copy(machines = s.machines?.map { m -> m.copy(usage = read.byNode[m.name]) }, usage = read) }
      }
    }
  }

  /**
   * Where the node list cannot be read (the API server silent, or refusing these credentials)
   * or is out of these credentials' reach, the machines from the Talos API alone: the roster,
   * then each machine's own read and health, the reads [followTalos] makes for a Node's row.
   * Adds what it follows to [followed].
   */
  private fun CoroutineScope.followAlone(data: ClusterData, followed: MutableList<Resource<*>>, update: ((FleetUiState.Ready) -> FleetUiState.Ready) -> Unit) {
    launch {
      combine(data.nodes.state.map { it.unread }, data.access.state.map { it.value?.nodes == false }) { unread, refused -> unread || refused }
        .distinctUntilChanged()
        .collectLatest { alone ->
          if (!alone) return@collectLatest update { it.copy(alone = null, aloneReading = false) }
          update { it.copy(aloneReading = true) }
          if (data.talosRoster !in followed) followed += data.talosRoster
          val started = mutableSetOf<String>()
          var told: List<RosterMachine>? = null
          data.talosRoster.state.collect { l ->
            // A failed read again keeps its error while it reads: that is not the roster's answer yet.
            if (l.refreshing || (l.value == null && l.error == null)) return@collect
            val roster = l.value
            // The roster and the end of its wait in one change: no state between them settles on the cluster's page.
            if (roster != told || roster == null) update { s -> (roster?.let(s::withRoster) ?: s).copy(aloneReading = false) }
            if (roster == null || roster == told) return@collect
            told = roster
            roster.filter { started.add(it.address) }.forEach { m ->
              val node = data.talosNode(m.address)
              val health = data.talosHealth(m.address)
              if (node !in followed) followed += listOf(node, health)
              launch { health.state.mapNotNull { it.value }.distinctUntilChanged().collect { h -> update { s -> s.withAlone(m.address) { it.copy(health = h) } } } }
              launch {
                node.state.collect { l ->
                  val info = l.value
                  when {
                    l.error != null -> update { s -> s.withAlone(m.address) { it.copy(error = if (l.error.kind in SILENT) txt(R.string.fleet_talos_silent) else l.error.sentence) } }
                    info != null ->
                      update { s ->
                        s.withAlone(m.address) { it.copy(hostname = info.hostname, runsEtcd = info.runsEtcd, version = info.version, unhealthyServices = info.unhealthyServices, error = null, load1 = info.load1, cpus = info.cpus) }
                      }
                  }
                }
              }
            }
          }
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
        val (reached, unreached) = nodes.map { Fleet.machine(it, now) }.filter { it.runsTalos }.partition { it.address != null }
        // A call that names no address is answered by the endpoint's machine: nothing is asked for these.
        unreached.forEach { m -> update { s -> s.withTalos(m.name) { it.copy(error = txt(R.string.fleet_talos_no_address)) } } }
        val fresh = reached.filter { started.add(it.address.orEmpty()) }
        fresh.forEach { m ->
          val node = data.talosNode(m.address)
          followed += node
          launch {
            node.state.collect { l ->
              val info = l.value
              when {
                // Silent, or answering and refusing (a certificate, a role): the row says which.
                l.error != null -> update { s -> s.withTalos(m.name) { it.copy(error = if (l.error.kind in SILENT) txt(R.string.fleet_talos_silent) else l.error.sentence) } }
                info != null -> update { s -> s.withTalos(m.name) { it.copy(version = info.version, unhealthyServices = info.unhealthyServices, error = null, load1 = info.load1, cpus = info.cpus, started = info.started) } }
              }
            }
          }
        }
        // Each machine's own read asks first: the page beside the list waits for those, not for the health checks.
        fresh.forEach { m ->
          val health = data.talosHealth(m.address)
          followed += health
          launch { health.state.mapNotNull { it.value }.distinctUntilChanged().collect { h -> update { s -> s.withTalos(m.name) { it.copy(health = h) } } } }
        }
      }
    }
  }
}

/** [s] with the health rules' findings on its machines from the Talos API alone, and those about them all as the fleet's. */
private fun withAloneFindings(s: FleetUiState.Ready, alone: List<TalosAlone>): FleetUiState.Ready {
  val byMachine = FleetHealth.findings(alone.map { it.subject() }, null).groupBy { it.machine }
  return s.copy(alone = alone.map { a -> byMachine[a.name].orEmpty().let { if (it == a.findings) a else a.copy(findings = it) } }, findings = byMachine[null].orEmpty())
}

/** What failed of the node and pod lists, as the Machines tab tells it and waits on it. */
private data class Failures(val problem: ReadFailure?, val since: Long?, val nodesUnread: Boolean, val podsFailed: Boolean, val nodesHeld: Boolean)

/** How long after the nodes answered the page beside the list waits for the Talos API of every machine: one call's timeout and a margin. */
internal const val TALOS_WAIT_MS = 12_000L

/** The kinds of failure where the Talos API is silent, as a machine's row says it; in the others it answered and refused. */
private val SILENT = setOf(FailureKind.OFFLINE, FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER, FailureKind.SERVER, FailureKind.OTHER)
