package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.talos.DiskFault
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.TalosEtcdMember
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.VolumeFault
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.Serializable

/** The read of the Talos API an item comes from. */
enum class TalosRead {
  SERVICES,
  FLEET,
  ETCD,
}

/**
 * What the Talos API tells on Now: a trouble of one machine, of the machines together, or of
 * etcd. Each says of itself what Now, the widget and the snapshot need, so the shared code tells
 * none of them apart.
 */
@Serializable
sealed interface TalosItem : AttentionItem {
  override val severity: Severity
    get() = Severity.WARN

  /** The read that finds it. */
  val read: TalosRead

  val id: ItemId

  /** As [AttentionItem.trouble]: items of one [ItemId.reasonClass] with the same are handled together. */
  val trouble: String

  /** The machine it is about; null for the machines together and for etcd. */
  val machine: String?
    get() = null

  /** When it began, where it is told. */
  val since: String?
    get() = null

  /** What it goes by where [id] has no name to show. */
  val title: Txt?
    get() = null

  /** The title of a card of several with the same [trouble], given their count and that trouble; null for one that has no like. */
  @get:StringRes
  val groupTitle: Int?
    get() = null

  /** What is wrong; [lasted] is how long since [since], null when that is not known. */
  fun message(lasted: Txt?): Txt

  /** The page it opens. */
  fun target(): NavKey

  /** A machine with [services] that are not healthy, and [why] of the first to look at; [node] is where the Talos API reaches it. */
  @Serializable
  data class Services(override val machine: String, val node: String?, val services: List<String>, val why: String? = null) : TalosItem {
    override val read
      get() = TalosRead.SERVICES

    override val id
      get() = ItemId(MACHINE, "", machine, "talos-service")

    /** Machines with the same services down go together, and one more service down is a change. */
    override val trouble
      get() = services.joinToString("+")

    override val groupTitle
      get() = R.string.now_group_talos_services

    override fun message(lasted: Txt?) = TalosItems.told(services, why)

    override fun target() = MachineKey(node, machine)
  }

  /** A machine whose clock is not in sync, [since] when it tells; [node] is where the Talos API reaches it. */
  @Serializable
  data class Time(override val machine: String, val node: String?, override val since: String?) : TalosItem {
    override val read
      get() = TalosRead.FLEET

    override val id
      get() = ItemId(MACHINE, "", machine, "talos-time")

    override val trouble
      get() = "talos-time"

    override val groupTitle
      get() = R.string.now_group_talos_time

    override fun message(lasted: Txt?) = if (lasted != null) txt(R.string.now_talos_time_for, lasted) else txt(R.string.now_talos_time)

    override fun target() = MachineKey(node, machine)
  }

  /** A machine with disks that fail their own check; [node] is where the Talos API reaches it. */
  @Serializable
  data class Disk(override val machine: String, val node: String?, val faults: List<DiskFault>) : TalosItem {
    override val severity: Severity
      get() = if (faults.any { it.readOnly }) Severity.FAIL else Severity.WARN

    override val read
      get() = TalosRead.FLEET

    override val id
      get() = ItemId(MACHINE, "", machine, "talos-disk")

    /** One more disk that fails, or another cause, is a change. */
    override val trouble
      get() = faults.joinToString("+") { it.key }

    override val groupTitle
      get() = R.string.now_group_talos_disk

    override fun message(lasted: Txt?) = faults.map { it.line() }.joined("; ")

    override fun target() = MachineKey(node, machine)
  }

  /** A machine with volumes that Talos cannot bring up; [node] is where the Talos API reaches it. */
  @Serializable
  data class Volume(override val machine: String, val node: String?, val faults: List<VolumeFault>) : TalosItem {
    override val read
      get() = TalosRead.FLEET

    override val id
      get() = ItemId(MACHINE, "", machine, "talos-volume")

    /** One more volume that fails is a change. */
    override val trouble
      get() = faults.joinToString("+") { it.name }

    override val groupTitle
      get() = R.string.now_group_talos_volume

    override fun message(lasted: Txt?) = faults.map { it.line() }.joined("\n")

    override fun target() = MachineKey(node, machine)
  }

  /** A machine out of the running stage [since] longer than a boot or an upgrade takes: [stage] is where it stands. */
  @Serializable
  data class Stage(override val machine: String, val node: String?, val stage: String, override val since: String) : TalosItem {
    override val read
      get() = TalosRead.FLEET

    override val id
      get() = ItemId(MACHINE, "", machine, "talos-stage")

    /** Machines stuck in the same stage go together, and another stage is a change. */
    override val trouble
      get() = stage

    override val groupTitle
      get() = R.string.now_group_talos_stage

    override fun message(lasted: Txt?) = txt(R.string.now_talos_stage, stage, lasted ?: "")

    override fun target() = MachineKey(node, machine)
  }

  /** A machine on its way back from a reboot asked here, [since] when: it stands for what is wrong with the machine meanwhile. [node] is where the Talos API reaches it. */
  @Serializable
  data class Rebooting(override val machine: String, val node: String?, override val since: String) : TalosItem {
    override val severity: Severity
      get() = Severity.UNDER_WAY

    override val read
      get() = TalosRead.SERVICES

    override val id
      get() = ItemId(MACHINE, "", machine, "talos-rebooting")

    override val trouble
      get() = "talos-rebooting"

    override val groupTitle
      get() = R.string.now_group_talos_rebooting

    override fun message(lasted: Txt?) = txt(R.string.now_talos_rebooting, lasted ?: "")

    override fun target() = MachineKey(node, machine)
  }

  /** Machines on different [versions] while nothing is being upgraded; [counts] are how many run each. */
  @Serializable
  data class Drift(val versions: List<String>, val counts: List<Int>) : TalosItem {
    override val read
      get() = TalosRead.FLEET

    override val id
      get() = ItemId("Talos", "", "versions", "talos-drift")

    /** Another set of versions is a change: an upgrade went on, or a machine came back on an old one. */
    override val trouble
      get() = versions.sorted().joinToString("+")

    override val title
      get() = txt(R.string.now_talos_drift_title)

    override fun message(lasted: Txt?) = txt(R.string.now_talos_drift, FleetHealth.versionCounts(versions.zip(counts)))

    override fun target() = TalosFleetKey(FleetHealth.VERSION)
  }

  /**
   * etcd raising [alarms], or with so few of its [voters] that one more failure stops writes
   * where [controlPlanes] machines could hold more. [node] is the control plane it was asked of.
   */
  @Serializable
  data class Etcd(val node: String?, val alarms: List<String>, val voters: Int, val controlPlanes: Int) : TalosItem {
    override val severity: Severity
      get() = if (alarms.isNotEmpty()) Severity.FAIL else Severity.WARN

    override val read
      get() = TalosRead.ETCD

    override val id
      get() = ItemId("etcd", "", "etcd", "etcd")

    override val trouble
      get() = if (alarms.isEmpty()) Reason.NO_MARGIN else alarms.joinToString("+")

    override fun message(lasted: Txt?) = if (alarms.isNotEmpty()) txt(R.string.now_etcd_alarm, alarms.joinToString()) else plural(R.plurals.now_etcd_no_margin, voters, voters)

    override fun target() = EtcdKey(node)
  }
}

private const val MACHINE = "Machine"

/** The items of Now worked out from what the Talos API answered; those of the health of the fleet are in [FleetHealth.attention]. */
object TalosItems {

  /** [services] that are not healthy, and [why] the first to look at is not, which names it: once when it is the only one. */
  fun told(services: List<String>, why: String?): Txt =
    if (why != null && services.size == 1) txt(R.string.now_talos_service_why, why) else listOfNotNull(plural(R.plurals.now_talos_services, services.size, services.joinToString()), why?.let(::raw)).joined("\n")

  /** The services of [machine] that are not healthy in its last answer, and why; none while it has not answered. */
  fun answered(machine: String, address: String?, info: TalosNodeInfo?): TalosItem.Services = TalosItem.Services(machine, address, info?.unhealthyServices.orEmpty(), info?.cause)

  /** Those of [machines], one item for each that answered, with a service that is not healthy. */
  fun services(machines: List<TalosItem.Services>): List<AttentionItem> = machines.filter { it.services.isNotEmpty() }.sortedBy { it.machine }.map { it.copy(services = it.services.sorted()) }

  /**
   * etcd when it raises an alarm, or when the loss of one more voting member would stop writes:
   * two voters, or one where the cluster has several control planes. A cluster built on a
   * single control plane never had a margin and is not listed for it. Null [members] (not read
   * yet) tell nothing about the margin.
   */
  fun etcd(members: List<TalosEtcdMember>?, alarms: List<String>, controlPlanes: Int, node: String?): List<AttentionItem> {
    val voters = members?.count { !it.isLearner } ?: 0
    val noMargin = voters > 0 && voters - (voters / 2 + 1) <= 0 && maxOf(voters, controlPlanes) > 1
    return if (alarms.isEmpty() && !noMargin) emptyList() else listOf(TalosItem.Etcd(node, alarms.sorted(), voters, controlPlanes))
  }

  /**
   * [items] without those of a machine that is not among [nodes], the names of the nodes of the
   * cluster: it was removed. One out of its running stage stays, as it may not have joined yet.
   */
  fun ofNodes(items: List<AttentionItem>, nodes: Set<String>): List<AttentionItem> =
    items.filter { item ->
      when (item) {
        is TalosItem.Stage -> true
        is TalosItem -> item.machine?.let { it in nodes } != false
        is AttentionItem.NodePressure -> item.node in nodes
        else -> true
      }
    }

  /**
   * [items] with the unhealthy services of a machine whose node is not ready told on that
   * node's item: one machine, one card.
   */
  fun fold(items: List<AttentionItem>): List<AttentionItem> {
    val down = items.filterIsInstance<AttentionItem.NodeNotReady>().map { it.node.metadata.name }.toSet()
    val services = items.filterIsInstance<TalosItem.Services>().filter { it.machine in down }.associateBy { it.machine }
    if (services.isEmpty()) return items
    return items.mapNotNull { item ->
      when {
        item is TalosItem.Services && item.machine in down -> null
        item is AttentionItem.NodeNotReady -> services[item.node.metadata.name]?.let { item.copy(talosServices = it.services, talosWhy = it.why) } ?: item
        else -> item
      }
    }
  }

  /**
   * [items] with what is wrong with a machine on its way back from a reboot asked here (its Node
   * not ready, a service, its clock, its stage) told as that reboot, once. [reboots] is when each
   * was sent (epoch milliseconds), by the Talos address of the machine.
   */
  fun rebooting(items: List<AttentionItem>, reboots: Map<String, Long>): List<AttentionItem> {
    if (reboots.isEmpty()) return items
    val told = mutableSetOf<String>()
    return items.mapNotNull { item ->
      val (machine, address) =
        when (item) {
          is AttentionItem.NodeNotReady -> item.node.metadata.name to item.node.address
          is TalosItem.Services -> item.machine to item.node
          is TalosItem.Time -> item.machine to item.node
          is TalosItem.Stage -> item.machine to item.node
          else -> return@mapNotNull item
        }
      val sent = reboots[address] ?: return@mapNotNull item
      if (told.add(machine)) TalosItem.Rebooting(machine, address, Instant.ofEpochMilli(sent).toString()) else null
    }
  }
}
