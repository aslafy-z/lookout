package casa.nerds.lookout.kube

import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.FleetSubject
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.talos.MachineHealth
import casa.nerds.lookout.text.Txt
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
  /** What the machine reports of its stage, its clock and a staged upgrade, from the Talos API; null until read. */
  val health: MachineHealth? = null,
  /** What the fleet's health rules found about it, one line each. */
  val findings: List<FleetFinding> = emptyList(),
) {
  val cpuPercent: Int?
    get() = NodeUsageParse.percent(usage?.cpuCores, cpuCores)

  val memoryPercent: Int?
    get() = NodeUsageParse.percent(usage?.memoryBytes, memoryBytes)

  /** Something about the machine itself, not what runs on it. */
  val down: Boolean
    get() = !ready || cordoned || unhealthyServices.isNotEmpty() || (link != null && link != "up") || health?.troubled == true

  val load: LoadLevel
    get() = LoadLevel.of(load1, cpus)

  val trouble: Boolean
    get() = down || failing > 0 || pending > 0 || load != LoadLevel.OK

  val rank: MachineRank
    get() = MachineRank.of(ready, talosError != null, down, load, failing, degraded, pending)
}

/**
 * How much a machine asks for, worst first: the one glyph of its row on the Machines tab, and
 * its place in its site.
 */
enum class MachineRank {
  /** It does not answer: its Node is not ready, or its Talos API is silent. */
  DOWN,

  /** It is up and something about it needs a look. */
  LOOK,

  /** It is up, and pods wait on it. */
  WAITING,
  FINE;

  companion object {
    /**
     * [ready] is the Node's Ready condition and [talosSilent] a Talos API that did not answer.
     * [flagged] is what else is said of the machine itself (cordoned, a Talos service unhealthy,
     * a KubeSpan link down, a stage or a clock that is off). A load however high, and pods
     * however many that fail or are degraded, are a look: the machine still answers.
     */
    fun of(ready: Boolean, talosSilent: Boolean, flagged: Boolean, load: LoadLevel, failing: Int, degraded: Int, pending: Int): MachineRank =
      when {
        !ready || talosSilent -> DOWN
        flagged || load != LoadLevel.OK || failing > 0 || degraded > 0 -> LOOK
        pending > 0 -> WAITING
        else -> FINE
      }
  }
}

/** Machines that share a topology zone. [machines] puts trouble first. */
data class FleetSite(val zone: String?, val machines: List<FleetMachine>) {
  val down: Boolean
    get() = machines.any { it.down }

  val trouble: Boolean
    get() = machines.any { it.trouble }
}

data class FleetSummary(val ready: Int, val machines: Int, val sites: Int)

object Fleet {

  const val ZONE = "topology.kubernetes.io/zone"

  fun machine(n: KubeNode, now: Instant = Instant.now()): FleetMachine {
    val ready = n.isReady
    val since = n.status.conditions.firstOrNull { it.type == "Ready" }?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
    return FleetMachine(
      name = n.metadata.name,
      address = n.internalIp,
      zone = n.metadata.labels[ZONE],
      controlPlane = n.isControlPlane,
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
    )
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
    )
  }

  /**
   * The pods of [pods] that run on the machine named [machine] (finished pods left out): those
   * not running cleanly first, the worst of them first, then the others by namespace and name.
   */
  fun podsOn(machine: String, pods: List<PodSummary>): List<PodSummary> =
    pods.filter { it.node == machine && it.state != PodState.DONE }.sortedWith(compareBy<PodSummary> { TROUBLE_ORDER.indexOf(it.state).let { i -> if (i < 0) TROUBLE_ORDER.size else i } }.thenBy { it.namespace }.thenBy { it.name })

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
   * Machines grouped by zone: in a site the machines that do not answer first, then by what is
   * said of the machine, then pods in trouble, then by name. Sites follow the same order by their
   * worst machine; the zoneless last.
   */
  fun sites(machines: List<FleetMachine>): List<FleetSite> =
    machines
      .groupBy { it.zone }
      .map { (zone, ms) -> FleetSite(zone, ms.sortedWith(compareByDescending<FleetMachine> { it.rank == MachineRank.DOWN }.thenByDescending { it.down }.thenByDescending { it.trouble }.thenByDescending { it.controlPlane }.thenBy { it.name })) }
      .sortedWith(compareBy<FleetSite> { it.zone == null }.thenByDescending { site -> site.machines.any { it.rank == MachineRank.DOWN } }.thenByDescending { it.down }.thenByDescending { it.trouble }.thenBy { it.zone })

  /**
   * [machines] each with what the health rules found about it, and what they found about the
   * fleet as a whole. [apiServer] is the API server's version, null until read.
   */
  fun withFindings(machines: List<FleetMachine>, apiServer: String?): Pair<List<FleetMachine>, List<FleetFinding>> {
    val found = FleetHealth.findings(machines.map { FleetSubject(it.name, it.address, it.talosVersion, it.kubelet, it.health) }, apiServer)
    val byMachine = found.groupBy { it.machine }
    return machines.map { m -> (byMachine[m.name].orEmpty()).let { if (it == m.findings) m else m.copy(findings = it) } } to byMachine[null].orEmpty()
  }

  fun summary(machines: List<FleetMachine>) = FleetSummary(ready = machines.count { it.ready }, machines = machines.size, sites = machines.mapNotNull { it.zone }.distinct().size)
}
