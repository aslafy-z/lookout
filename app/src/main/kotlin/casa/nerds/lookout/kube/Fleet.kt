package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.FleetSubject
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.talos.MachineHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/**
 * One machine as the Machines tab lists it. [pods] and the counts are null until the pod list
 * answers; the Talos fields until the Talos API does.
 */
data class FleetMachine(
  val name: String,
  val address: String?,
  val zone: String?,
  val controlPlane: Boolean,
  val ready: Boolean,
  /** How long it has been NotReady, when it is. */
  val notReadyFor: Duration?,
  val cordoned: Boolean,
  val cpu: Txt?,
  val memory: String?,
  /** Allocatable CPU in cores and memory in bytes, to put [usage] in proportion. */
  val cpuCores: Double? = null,
  val memoryBytes: Double? = null,
  val maxPods: Int?,
  val kubelet: String,
  val runsTalos: Boolean,
  /** How it was installed, as its Node tells. */
  val origin: NodeOrigin? = null,
  val pods: Int? = null,
  val failing: Int = 0,
  val pending: Int = 0,
  val degraded: Int = 0,
  val talosVersion: String? = null,
  val unhealthyServices: List<String> = emptyList(),
  /** KubeSpan link state from the machine answering the Talos API ("up", "down"), with its handshake. */
  val link: String? = null,
  val linkHandshake: Instant? = null,
  /** Why the Talos API did not answer, in one sentence for the machine's row; null while it answers. */
  val talosError: Txt? = null,
  /** The 1 minute load and the CPUs that share it, from the Talos API; null and 0 until read. */
  val load1: Double? = null,
  val cpus: Int = 0,
  /** What it uses now, from metrics-server or the metrics integration; null until read. */
  val usage: NodeUsage? = null,
  /** Its disk as Now tells it ([NodeDisks.toldAt]), by its kubelet; null while it has room, or until read. */
  val disk: DiskFill? = null,
  /** What the machine reports of its stage, its clock and a staged upgrade, from the Talos API; null until read. */
  val health: MachineHealth? = null,
  /** What the fleet's health rules found about it, one line each. */
  val findings: List<FleetFinding> = emptyList(),
  /** Its roles other than the control plane's, from its `node-role.kubernetes.io/` labels. */
  val roles: List<String> = emptyList(),
  /** The pool it belongs to ([NodePools]); null when nothing tells one. */
  val pool: NodePool? = null,
  /** The pressure conditions its kubelet reports: MemoryPressure, DiskPressure, PIDPressure. */
  val pressures: List<String> = emptyList(),
  /** The other problems the node reports against itself ([KubeNode.problems]): KernelDeadlock, StorageReady=False. */
  val problems: List<String> = emptyList(),
  /**
   * What runs because of the machine and breaks on it: the DaemonSets and static pods whose pod on it fails or is degraded,
   * by name ([Fleet.nodePod]). A CNI, a CSI driver or kube-proxy that breaks on one machine is most often the machine.
   */
  val nodePods: List<String> = emptyList(),
  /** The names of the critical alerts about the machine itself, the oldest first; none without an Alertmanager. */
  val criticalAlerts: List<String> = emptyList(),
  /** When a reboot was sent to it from here, while it is on its way back. */
  val rebooting: Instant? = null,
  /** When its Node was made, while it joins the cluster ([KubeNode.joiningSince]). */
  val joining: Instant? = null,
  /** The startup taint that still closes it to new pods though it is ready ([KubeNode.leftClosed]). */
  val closed: LeftClosed? = null,
  /** When its Node was made. */
  val made: Instant? = null,
  /** When it last started, as its Talos API or its kubelet told; null until read. */
  val started: Instant? = null,
) {
  /** With its disk as [told] by its kubelet: one with room again only while the pressure it ended is still reported. */
  fun withDisk(told: DiskFill?): FleetMachine = copy(disk = told?.takeIf { it.nearlyFull || pressures.isNotEmpty() })

  /** Everything its node reports against itself, what it is short of first. */
  val reports: List<String>
    get() = pressures + problems

  val cpuPercent: Int?
    get() = NodeUsageParse.percent(usage?.cpuCores, cpuCores)

  val memoryPercent: Int?
    get() = NodeUsageParse.percent(usage?.memoryBytes, memoryBytes)

  /** How full, in percent, the metrics store says a filesystem is that [disk] does not tell of, from [NodeUsage.FULL_WARN]; null for none. */
  val otherFull: Double?
    get() = usage?.fullest?.takeIf { it >= NodeUsage.FULL_WARN && it > (disk?.percent ?: 0) + SAME_DISK }

  /** Something about the machine itself, not what runs on it; a store saying it runs short ([NodeUsage.short]) too. */
  val down: Boolean
    get() = (!ready && joining == null) || cordoned || closed != null || reports.isNotEmpty() || unhealthyServices.isNotEmpty() || nodePods.isNotEmpty() || (link != null && link != "up") || health?.troubled == true || disk != null || usage?.short == true

  private companion object {
    /** What two measures of one filesystem may differ by, in percent, as they are read minutes apart while it fills. */
    const val SAME_DISK = 5
  }

  val load: LoadLevel
    get() = LoadLevel.of(load1, cpus)

  /**
   * Something about the machine needs a look: [down], a critical alert, or a load above its CPUs. Its other pods, however they fare, are
   * theirs, not the machine's; only those that run because of it count ([nodePods]).
   */
  val trouble: Boolean
    get() = down || criticalAlerts.isNotEmpty() || load != LoadLevel.OK

  val rank: MachineRank
    get() =
      when {
        rebooting != null -> MachineRank.REBOOTING
        joining != null -> MachineRank.JOINING
        else -> MachineRank.of(ready, talosError != null, criticalAlerts.isNotEmpty(), down, load)
      }
}

/**
 * How much a machine asks for, worst first: the one glyph of its row on the Machines tab, and
 * its place in its site.
 */
enum class MachineRank {
  /** It does not answer: its Node is not ready, or its Talos API is silent. */
  DOWN,

  /** It answers and a critical alert is about it: red, as on its page. */
  ALERT,

  /** It is up and something about the machine itself needs a look. */
  LOOK,

  /** It is on its way back from a reboot asked here: whatever else is said of it is expected. */
  REBOOTING,

  /** Its Node was made minutes ago and has not been ready yet: its network starts first. */
  JOINING,
  FINE;

  companion object {
    /**
     * [ready] is the Node's Ready condition and [talosSilent] a Talos API that did not answer.
     * [critical] is a critical alert about the machine.
     * [flagged] is what else is said of the machine itself (cordoned, closed by a startup taint, under pressure, a Talos service unhealthy,
     * a KubeSpan link down, a stage or a clock that is off, a metrics store saying it runs short, a DaemonSet or a static pod
     * that breaks on it). A load however high is a look: the machine still answers. Other pods that fail, are degraded or
     * wait are not: such a pod on a sound machine is the pod's trouble, shown on the pod and its workload.
     */
    fun of(ready: Boolean, talosSilent: Boolean, critical: Boolean, flagged: Boolean, load: LoadLevel): MachineRank =
      when {
        !ready || talosSilent -> DOWN
        critical -> ALERT
        flagged || load != LoadLevel.OK -> LOOK
        else -> FINE
      }
  }
}

/**
 * Machines that share a topology zone, or the value of the label chosen for the cluster when
 * [pool]: [name] is then that value. [machines] puts trouble first.
 */
data class FleetSite(val name: String?, val machines: List<FleetMachine>, val pool: Boolean = false) {
  val down: Boolean
    get() = machines.any { it.down }

  val trouble: Boolean
    get() = machines.any { it.trouble }
}

/** What the Machines tab groups a large cluster by: the tab picks ([Fleet.grouping]) until the person does. */
enum class FleetGrouping {
  POOL,
  ZONE,
  ROLE,

  /** One list of every machine. */
  NONE,
}

/** How the Machines tab draws a cluster's machines, as its menu offers it: by their number, or as the person chose. */
enum class FleetLayoutChoice {
  AUTOMATIC,
  CARDS,
  ROWS,
  GRID;

  companion object {
    /** The choice [list] and [grid] stand for: rows as a [grid] are the grid, no [list] is automatic. */
    fun of(list: FleetList?, grid: Boolean): FleetLayoutChoice =
      when (list) {
        null -> AUTOMATIC
        FleetList.CARDS -> CARDS
        FleetList.ROWS -> if (grid) GRID else ROWS
      }
  }
}

/** How the Machines tab draws the machines when the person chose it: else it goes by their number ([FleetLayout.compact]). */
enum class FleetList {
  /** A card per machine, under its site. */
  CARDS,

  /** A row per machine, under folding groups. */
  ROWS,
}

/** What a group of machines is: [FleetGroup.name] is then a pool, a zone or a role. */
enum class GroupKind {
  CONTROL_PLANE,
  POOL,
  ZONE,
  ROLE,
  ALL,
}

/** How much of a group the Machines tab shows. */
enum class Fold {
  /** Its header alone. */
  FOLDED,

  /** The machines that need a look, and a line for the others. */
  TROUBLE,
  OPEN,
}

/**
 * Machines that share a pool, a zone or a role, worst first. [name] is null for the control
 * planes, for every machine at once, and for the machines no pool, zone or role names.
 */
data class FleetGroup(val kind: GroupKind, val name: String?, val machines: List<FleetMachine>) {
  /** Its place in what is kept per group: unique among the groups of a grouping. */
  val key: String = kind.name + "/" + name.orEmpty()

  val ready: Int = machines.count { it.ready }

  /** The rank of its worst machine: the glyph of its header. */
  val worst: MachineRank = machines.minOf { it.rank }

  /** How many of its machines are not [MachineRank.FINE]; they are the first of [machines]. */
  val troubled: Int = machines.count { it.rank != MachineRank.FINE }
}

/** When the Machines tab leaves the cards for rows, and when it folds its groups. */
object FleetLayout {
  /**
   * A card is 100 dp or more, so a phone shows six at once: up to 12 machines are two screens
   * and keep the cards. Beyond, a machine is a row of 48 dp, fifteen to a screen.
   */
  const val CARDS_UP_TO = 12

  /**
   * Up to 20 machines, the rows and their headers fit in a screen and a half and every group
   * is open. Beyond, a group as expected folds to its header, so what needs a look stays on
   * the first screen.
   */
  const val OPEN_UP_TO = 20

  /** A group in trouble with at most this many machines as expected shows them all. */
  private const val FEW = 3

  /** Whether [machines] are rows under folding groups: as [list] says, else beyond [CARDS_UP_TO]. */
  fun compact(machines: Int, list: FleetList? = null): Boolean =
    when (list) {
      FleetList.ROWS -> true
      FleetList.CARDS -> false
      null -> machines > CARDS_UP_TO
    }

  /**
   * How much of [group] shows until the person folds or unfolds it, in a cluster of [machines].
   * As a [grid] every group is open: a cell is small enough for the whole cluster to show.
   */
  fun fold(group: FleetGroup, machines: Int, grid: Boolean = false): Fold {
    val troubled = group.troubled
    return when {
      grid || machines <= OPEN_UP_TO || group.kind == GroupKind.ALL -> Fold.OPEN
      troubled == 0 -> Fold.FOLDED
      group.machines.size - troubled > FEW -> Fold.TROUBLE
      else -> Fold.OPEN
    }
  }

  /** The machines of [group] that show when it is [fold]. */
  fun shown(group: FleetGroup, fold: Fold): List<FleetMachine> =
    when (fold) {
      Fold.FOLDED -> emptyList()
      Fold.TROUBLE -> group.machines.take(group.troubled)
      Fold.OPEN -> group.machines
    }
}

/** [values] is how many values of the [label] chosen for the cluster its machines carry; [label] is null when none is chosen or carried. */
data class FleetSummary(val ready: Int, val machines: Int, val sites: Int, val label: String? = null, val values: Int = 0)

object Fleet {

  const val ZONE = "topology.kubernetes.io/zone"

  /**
   * Where the machine [name] is: at the address its Node has in [nodes], else at [opened], the one its
   * page was opened with. A network may give a machine another address while a page of it stays open.
   */
  fun addressNow(name: String, nodes: List<KubeNode>?, opened: String?): String? = nodes?.firstOrNull { it.metadata.name == name }?.address ?: opened

  fun machine(n: KubeNode, now: Instant = Instant.now(), kubeadm: Boolean? = null): FleetMachine {
    val ready = n.isReady
    val since = n.status.conditions.firstOrNull { it.type == "Ready" }?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
    return FleetMachine(
      name = n.metadata.name,
      address = n.address,
      zone = n.metadata.labels[ZONE],
      controlPlane = n.isControlPlane,
      roles = NodePools.roles(n.metadata.labels),
      pressures = n.pressures,
      problems = n.problems(now).map { it.told },
      ready = ready,
      notReadyFor = if (!ready) since?.let { Duration.between(it, now) } else null,
      cordoned = n.spec.unschedulable,
      cpu = n.status.allocatable["cpu"]?.let(KindPages::cores),
      memory = n.status.allocatable["memory"]?.let(KindPages::bytes),
      cpuCores = n.status.allocatable["cpu"]?.let(NodeUsageParse::cores),
      memoryBytes = n.status.allocatable["memory"]?.let(NodeUsageParse::bytes),
      maxPods = n.status.allocatable["pods"]?.toIntOrNull(),
      kubelet = n.status.nodeInfo.kubeletVersion,
      runsTalos = n.runsTalos,
      origin = NodeOrigin.of(n, kubeadm),
      joining = n.joiningSince(now),
      closed = n.leftClosed(now),
      made = instant(n.metadata.creationTimestamp),
    )
  }

  /** [machines] with those on their way back from a reboot asked here: [reboots] is when each was sent (epoch milliseconds), by its address. */
  fun withReboots(machines: List<FleetMachine>, reboots: Map<String, Long>): List<FleetMachine> = machines.map { m -> m.copy(rebooting = reboots[m.address]?.let(Instant::ofEpochMilli)) }

  /**
   * Every node of [nodes] as a machine, each with its pool: [poolLabel] is the label the person
   * chose for the cluster, [kubeadm] whether it holds kubeadm's ConfigMap ([NodeOrigin.of]).
   */
  fun machines(nodes: List<KubeNode>, now: Instant = Instant.now(), poolLabel: String? = null, kubeadm: Boolean? = null): List<FleetMachine> {
    val pools = NodePools.of(nodes.map { PoolSubject(it.metadata.name, it.metadata.labels, it.metadata.annotations, it.isControlPlane) }, poolLabel)
    return nodes.map { n -> machine(n, now, kubeadm).let { m -> pools[m.name]?.let { m.copy(pool = it) } ?: m } }
  }

  /** The machines that run Talos and have an address the Talos API can forward to, by name. */
  fun talosMachines(nodes: List<KubeNode>, now: Instant = Instant.now()): List<FleetMachine> =
    nodes.map { machine(it, now) }.filter { it.runsTalos && it.address != null }.sortedBy { it.name }

  /** [machine] with the counts of [pods] that run on it (finished pods left out). */
  fun withPods(machine: FleetMachine, pods: List<PodSummary>): FleetMachine {
    val mine = pods.filter { it.node == machine.name && it.state != PodState.DONE }
    return machine.copy(
      pods = mine.size,
      failing = mine.count { it.state == PodState.FAIL },
      pending = mine.count { it.state == PodState.PENDING },
      degraded = mine.count { it.state == PodState.WARN },
      nodePods = mine.filter { (it.state == PodState.FAIL || it.state == PodState.WARN) && nodePod(it) }.map { p -> p.meta.ownerReferences.firstOrNull { it.kind == "DaemonSet" }?.name ?: p.name }.distinct().sorted(),
    )
  }

  /**
   * Whether [pod] runs because of its machine rather than on it by chance: a DaemonSet's pod, or a static pod the kubelet
   * starts from a file (owned by its Node). Its trouble then says something of the machine.
   */
  fun nodePod(pod: PodSummary): Boolean = pod.meta.ownerReferences.any { it.kind == "DaemonSet" || it.kind == "Node" }

  /**
   * The pods of [pods] that run on the machine named [machine] (finished pods left out): those
   * not running cleanly first, the worst of them first, then the others by namespace and name.
   */
  fun podsOn(machine: String, pods: List<PodSummary>): List<PodSummary> =
    pods.filter { it.node == machine && it.state != PodState.DONE }.sortedWith(compareBy<PodSummary> { TROUBLE_ORDER.indexOf(it.state).let { i -> if (i < 0) TROUBLE_ORDER.size else i } }.thenBy { it.namespace }.thenBy { it.name })

  /**
   * What a cordoned machine still holds, from the [pods] on it: the ones that run because of the machine ([nodePod]) stay
   * whatever is drained. Where the credentials do not list the pods of every namespace, the list is not [whole]: what it
   * holds is a least, and nothing in it says nothing (null).
   */
  fun leftToDrain(pods: List<PodSummary>, whole: Boolean): Txt? {
    val left = pods.count { !nodePod(it) }
    return when {
      left > 0 -> plural(if (whole) R.plurals.machine_left_to_drain else R.plurals.machine_left_to_drain_least, left, left)
      !whole -> null
      pods.isEmpty() -> txt(R.string.machine_drained_bare)
      else -> txt(R.string.machine_drained)
    }
  }

  /** The states of a pod that is not running cleanly, worst first. */
  private val TROUBLE_ORDER = listOf(PodState.FAIL, PodState.PENDING, PodState.WARN)

  /** The pods that run on each machine, by its name (finished pods left out), in the order of [pods]. */
  fun podsByMachine(pods: List<PodSummary>): Map<String, List<PodSummary>> {
    val byMachine = HashMap<String, MutableList<PodSummary>>()
    for (pod in pods) if (pod.node != null && pod.state != PodState.DONE) byMachine.getOrPut(pod.node) { ArrayList() }.add(pod)
    return byMachine
  }

  /** Each of [machines] with the counts of [pods] that run on it. */
  fun withPods(machines: List<FleetMachine>, pods: List<PodSummary>): List<FleetMachine> = withPods(machines, podsByMachine(pods))

  /** Each of [machines] with the counts of its pods in [byMachine], as [podsByMachine] sorts them. */
  fun withPods(machines: List<FleetMachine>, byMachine: Map<String, List<PodSummary>>): List<FleetMachine> = machines.map { withPods(it, byMachine[it.name].orEmpty()) }

  /**
   * Whether the label chosen for the cluster names the pools of [machines] ([NodePools.carried]):
   * its values then make the groups.
   */
  fun byChosenLabel(machines: List<FleetMachine>): Boolean = machines.any { it.pool?.source == PoolSource.CHOSEN }

  /**
   * Machines grouped by zone, or by the value of the label chosen for the cluster
   * ([byChosenLabel]; the machines without it share the group of no pool): in a site the
   * machines that do not answer first, then those with a critical alert, then by what is said of the
   * machine, then pods in trouble, then by name. Sites follow the same order by their worst machine; the ungrouped
   * last.
   */
  fun sites(machines: List<FleetMachine>): List<FleetSite> {
    val pool = byChosenLabel(machines)
    return machines
      .groupBy { if (pool) it.pool?.name else it.zone }
      .map { (name, ms) -> FleetSite(name, ms.sortedWith(WORST_FIRST), pool) }
      .sortedWith(compareBy<FleetSite> { it.name == null }.thenBy { site -> site.machines.minOf { it.rank } }.thenByDescending { it.down }.thenByDescending { it.trouble }.thenBy { it.name })
  }

  /** [machines], the one that most needs a look first, whatever its group or site. */
  fun worstFirst(machines: List<FleetMachine>): List<FleetMachine> = machines.sortedWith(WORST_FIRST)

  /** Machines that do not answer first, then those with a critical alert, then by what is said of the machine, then a load above its CPUs, control planes, then by name. */
  private val WORST_FIRST = compareBy<FleetMachine> { it.rank }.thenByDescending { it.down }.thenByDescending { it.trouble }.thenByDescending { it.controlPlane }.thenBy { it.name }

  /**
   * [machines] in the groups of [grouping], each with its machines worst first. The control
   * planes are a group of their own, the first, whatever the grouping; a cluster that shows
   * none (a managed one) has no such group. Then the groups by their worst machine, by name
   * among equals, and the machines that nothing groups last. [FleetGrouping.NONE] is one group
   * of every machine.
   */
  fun groups(machines: List<FleetMachine>, grouping: FleetGrouping): List<FleetGroup> {
    if (grouping == FleetGrouping.NONE) return if (machines.isEmpty()) emptyList() else listOf(FleetGroup(GroupKind.ALL, null, machines.sortedWith(WORST_FIRST)))
    val (control, others) = machines.partition { it.controlPlane }
    val kind =
      when (grouping) {
        FleetGrouping.POOL -> GroupKind.POOL
        FleetGrouping.ZONE -> GroupKind.ZONE
        else -> GroupKind.ROLE
      }
    val rest =
      others
        .groupBy { m ->
          when (grouping) {
            FleetGrouping.POOL -> m.pool?.name
            FleetGrouping.ZONE -> m.zone
            else -> m.roles.firstOrNull()
          }
        }
        .map { (name, ms) -> FleetGroup(kind, name, ms.sortedWith(WORST_FIRST)) }
        .sortedWith(compareBy<FleetGroup> { it.name == null }.thenBy { it.worst }.thenBy { it.name })
    return listOfNotNull(control.takeIf { it.isNotEmpty() }?.let { FleetGroup(GroupKind.CONTROL_PLANE, null, it.sortedWith(WORST_FIRST)) }) + rest
  }

  /**
   * How [machines] are grouped until the person chooses: by pool when a label is chosen for the
   * cluster and it names the pools ([byChosenLabel]), or when the pools tell them apart, else by
   * zone when the zones do, else by pool when there is one, else by role, which at least sets the
   * control planes apart.
   */
  fun grouping(machines: List<FleetMachine>): FleetGrouping {
    val workers = machines.filter { !it.controlPlane }
    return when {
      byChosenLabel(machines) -> FleetGrouping.POOL
      workers.mapNotNull { it.pool?.name }.distinct().size >= 2 -> FleetGrouping.POOL
      workers.mapNotNull { it.zone }.distinct().size >= 2 -> FleetGrouping.ZONE
      workers.any { it.pool != null } -> FleetGrouping.POOL
      else -> FleetGrouping.ROLE
    }
  }

  /**
   * [machines] each with what the health rules found about it, and what they found about the
   * fleet as a whole. [apiServer] is the API server's version, null until read.
   */
  fun withFindings(machines: List<FleetMachine>, apiServer: String?, now: Instant): Pair<List<FleetMachine>, List<FleetFinding>> {
    val found = FleetHealth.findings(machines.map { FleetSubject(it.name, it.address, it.talosVersion, it.kubelet, it.health, MachineStart.restarted(it.started, it.made, now)) }, apiServer)
    val byMachine = found.groupBy { it.machine }
    return machines.map { m -> (byMachine[m.name].orEmpty()).let { if (it == m.findings) m else m.copy(findings = it) } } to byMachine[null].orEmpty()
  }

  fun summary(machines: List<FleetMachine>): FleetSummary {
    val chosen = machines.mapNotNull { m -> m.pool?.takeIf { it.source == PoolSource.CHOSEN } }
    return FleetSummary(ready = machines.count { it.ready }, machines = machines.size, sites = machines.mapNotNull { it.zone }.distinct().size, label = chosen.firstOrNull()?.key, values = chosen.map { it.name }.distinct().size)
  }
}
