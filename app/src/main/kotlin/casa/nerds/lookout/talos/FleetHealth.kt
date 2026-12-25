package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable

@Serializable data class UnmetCondition(val name: String = "", val reason: String = "")

@Serializable data class MachineReadiness(val ready: Boolean = false, val unmetConditions: List<UnmetCondition> = emptyList())

/** The spec of the MachineStatus resource: where the machine is in its life, and what keeps it from being ready. */
@Serializable data class MachineStatusSpec(val stage: String = "", val status: MachineReadiness = MachineReadiness())

/** The spec of the TimeStatus resource. A machine told not to sync its clock (a container) reports itself synced. */
@Serializable data class TimeStatusSpec(val synced: Boolean = false, val syncDisabled: Boolean = false)

@Serializable data class MetaKeySpec(val value: String = "")

/**
 * What a Talos machine reports of itself through its MachineStatus, its TimeStatus, the META key
 * that holds the image of an upgrade staged for its next reboot, and the SMARTStatus of each disk.
 * A part the machine does not have, or did not let be read, stays null.
 */
data class MachineHealth(
  /** `running`, `booting`, `upgrading`..., as the MachineStatus spells it. */
  val stage: String? = null,
  val ready: Boolean? = null,
  val unmet: List<UnmetCondition> = emptyList(),
  /** When the MachineStatus last changed: the stage or what is unmet. */
  val statusSince: Instant? = null,
  val timeSynced: Boolean? = null,
  val timeSyncDisabled: Boolean = false,
  /** When the TimeStatus last changed. */
  val timeSince: Instant? = null,
  /** The installer image of a staged upgrade, when one waits. */
  val stagedUpgrade: String? = null,
  /** The SMART health of the disks by device path; empty before Talos 1.15 or when it is not collected. */
  val disks: Map<String, SmartSpec> = emptyMap(),
  /** The volumes that failed. */
  val volumeFaults: List<VolumeFault> = emptyList(),
) {
  val running: Boolean
    get() = stage == null || stage == FleetHealth.RUNNING

  val timeOff: Boolean
    get() = timeSynced == false && !timeSyncDisabled

  /** The disks that fail their own check. */
  val diskFaults: List<DiskFault>
    get() = disks.values.mapNotNull { it.fault }.sortedBy { it.disk }

  /** Something a person may have to look at: not running, not ready, a clock that drifts, a disk or a volume that fails. */
  val troubled: Boolean
    get() = !running || ready == false || timeOff || diskFaults.isNotEmpty() || volumeFaults.isNotEmpty()
}

/** One machine as the fleet's health rules see it; the Talos parts are null until read, or without Talos. [restarted] is when it last did, while that is news. */
data class FleetSubject(val name: String, val address: String?, val talosVersion: String?, val kubelet: String, val health: MachineHealth?, val restarted: Instant? = null)

enum class FindingLevel {
  WARN,
  NOTE,
}

/** One thing the fleet's health rules found, about [machine] or, without one, about the fleet. */
sealed interface FleetFinding {
  val machine: String?
  val level: FindingLevel

  /** Machines run different Talos versions: each version with how many run it, the most common first. */
  data class TalosDrift(val versions: List<Pair<String, Int>>, val upgrading: Boolean) : FleetFinding {
    override val machine: String?
      get() = null

    override val level: FindingLevel
      get() = if (upgrading) FindingLevel.NOTE else FindingLevel.WARN
  }

  /** A kubelet whose minor version is [behind] the API server's: negative when it is ahead, which is never supported. */
  data class KubeletSkew(override val machine: String, val kubelet: String, val apiServer: String, val behind: Int, val supported: Int) : FleetFinding {
    val withinSupport: Boolean
      get() = behind in 0..supported

    override val level: FindingLevel
      get() = if (withinSupport) FindingLevel.NOTE else FindingLevel.WARN
  }

  /** A machine that is not in the running stage. */
  data class Stage(override val machine: String, val stage: String, val since: Instant?) : FleetFinding {
    override val level: FindingLevel
      get() = FindingLevel.WARN
  }

  /** A machine that is not ready, with the conditions it does not meet. */
  data class Unmet(override val machine: String, val conditions: List<UnmetCondition>) : FleetFinding {
    override val level: FindingLevel
      get() = FindingLevel.WARN
  }

  data class TimeNotSynced(override val machine: String, val since: Instant?) : FleetFinding {
    override val level: FindingLevel
      get() = FindingLevel.WARN
  }

  /** A disk that fails its own check. */
  data class Disk(override val machine: String, val fault: DiskFault) : FleetFinding {
    override val level: FindingLevel
      get() = FindingLevel.WARN
  }

  /** A volume that Talos cannot bring up. */
  data class Volume(override val machine: String, val fault: VolumeFault) : FleetFinding {
    override val level: FindingLevel
      get() = FindingLevel.WARN
  }

  /** An upgrade to [image] waits for the machine's next reboot. */
  data class StagedUpgrade(override val machine: String, val image: String) : FleetFinding {
    override val level: FindingLevel
      get() = FindingLevel.NOTE
  }

  /** A machine that restarted [at] a moment ago, whoever asked for it: what it runs was cut off. */
  data class Restarted(override val machine: String, val at: Instant) : FleetFinding {
    override val level: FindingLevel
      get() = FindingLevel.NOTE
  }

  /** The finding in one line. */
  fun line(now: Instant): Txt =
    when (this) {
      is TalosDrift -> txt(if (upgrading) R.string.fleet_health_drift_upgrading else R.string.fleet_health_drift, FleetHealth.versionCounts(versions))
      is KubeletSkew ->
        when {
          behind < 0 -> txt(R.string.fleet_health_kubelet_ahead, kubelet, apiServer)
          withinSupport -> txt(R.string.fleet_health_kubelet_within, kubelet, apiServer)
          else -> plural(R.plurals.fleet_health_kubelet_behind, behind, kubelet, behind, apiServer, supported)
        }
      is Stage -> since?.let { txt(R.string.fleet_health_stage_for, stage, FleetHealth.lasted(it, now)) } ?: txt(R.string.fleet_health_stage, stage)
      is Unmet -> txt(R.string.fleet_health_unmet, conditions.joinToString("; ") { if (it.reason.isEmpty()) it.name else "${it.name}: ${it.reason}" })
      is TimeNotSynced -> since?.let { txt(R.string.fleet_health_time_for, FleetHealth.lasted(it, now)) } ?: txt(R.string.fleet_health_time)
      is Disk -> fault.line()
      is Volume -> fault.line()
      is StagedUpgrade -> txt(R.string.fleet_health_staged, image)
      is Restarted -> txt(R.string.fleet_health_restarted, FleetHealth.lasted(at, now))
    }
}

/** The health of a fleet of Talos machines, from what each one reports and from the versions of the cluster. */
object FleetHealth {
  const val RUNNING = "running"

  /** The types read per machine, and the ids they are read under. */
  const val MACHINE_STATUS = "MachineStatuses.runtime.talos.dev"
  const val MACHINE_STATUS_ID = "machine"
  const val TIME_STATUS = "TimeStatuses.v1alpha1.talos.dev"
  const val TIME_STATUS_ID = "node"
  const val META_KEY = "MetaKeys.runtime.talos.dev"

  /** The types listed per machine: one resource per disk, and one per volume. */
  const val SMART = "SMARTStatuses.block.talos.dev"
  const val VOLUMES = "VolumeStatuses.block.talos.dev"

  /** The resource that holds a machine's Talos version: what Now opens, on every machine, for versions that differ. */
  const val VERSION = "Versions.runtime.talos.dev"

  /** The META key Talos writes the installer image of a staged upgrade under; the only META key read. */
  const val STAGED_UPGRADE_ID = "0x07"

  /** The stages a machine passes through while it is upgraded. */
  private val UPGRADE_STAGES = setOf("upgrading", "rebooting", "booting", "installing")

  /** A clock is given this long to sync after a boot before Now lists it. */
  val TIME_GRACE: Duration = Duration.ofMinutes(5)

  /** A boot, a reboot or an upgrade is given this long before Now lists the machine, and Talos to bring up a volume that failed. */
  val STAGE_GRACE: Duration = Duration.ofMinutes(10)

  /** Versions that differ this long after the last machine changed state are not an upgrade under way. */
  val DRIFT_GRACE: Duration = Duration.ofMinutes(30)

  /** Minor versions a kubelet may be behind its API server: three, two for a kubelet before 1.25. */
  fun supportedSkew(kubeletMinor: Int): Int = if (kubeletMinor < 25) 2 else 3

  /**
   * The health of the machine [get] and [list] read: three resources, each by its type and id,
   * and the ones of [SMART] and [VOLUMES], asked at once. [get] answers null for a resource the machine does
   * not have or a type it does not define, [list] nothing for such a type. A failure of the
   * MachineStatus read is the failure of the whole; the others are extras and leave their part out.
   */
  suspend fun read(list: suspend (type: String) -> List<CosiResource> = { emptyList() }, get: suspend (type: String, id: String) -> CosiResource?): MachineHealth = coroutineScope {
    suspend fun <T> extra(read: suspend () -> T): T? =
      try {
        read()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        null
      }
    val time = async { extra { get(TIME_STATUS, TIME_STATUS_ID) } }
    val staged = async { extra { get(META_KEY, STAGED_UPGRADE_ID) } }
    val smart = async { extra { list(SMART) } }
    val volumes = async { extra { list(VOLUMES) } }
    of(get(MACHINE_STATUS, MACHINE_STATUS_ID), time.await(), staged.await(), smart.await().orEmpty(), volumes.await().orEmpty())
  }

  /** The health the resources tell, each null when the machine has none; [smart] is one per disk, [volumes] one per volume. */
  fun of(status: CosiResource?, time: CosiResource?, staged: CosiResource?, smart: List<CosiResource> = emptyList(), volumes: List<CosiResource> = emptyList()): MachineHealth {
    val s = status?.let { runCatching { it.spec(MachineStatusSpec.serializer()) }.getOrNull() }
    val t = time?.let { runCatching { it.spec(TimeStatusSpec.serializer()) }.getOrNull() }
    val image = staged?.let { runCatching { it.spec(MetaKeySpec.serializer()) }.getOrNull() }?.value?.trim()
    return MachineHealth(
      stage = s?.stage?.takeIf { it.isNotEmpty() },
      ready = s?.status?.ready,
      unmet = s?.status?.unmetConditions.orEmpty(),
      statusSince = status?.updated ?: status?.created,
      timeSynced = t?.synced,
      timeSyncDisabled = t?.syncDisabled ?: false,
      timeSince = time?.updated ?: time?.created,
      stagedUpgrade = image?.takeIf { it.isNotEmpty() },
      disks = smart.mapNotNull { r -> runCatching { r.spec(SmartSpec.serializer()) }.getOrNull() }.filter { it.devPath.isNotEmpty() }.associateBy { it.devPath },
      volumeFaults =
        volumes
          .mapNotNull { r -> runCatching { r.spec(VolumeSpec.serializer()) }.getOrNull()?.takeIf { it.failed }?.let { VolumeFault(r.id, it.errorMessage.trim(), (r.updated ?: r.created)?.toString()) } }
          .sortedBy { it.name },
    )
  }

  /**
   * What is found on [machines], the fleet's own findings first, then each machine's in the order
   * of [machines]: Talos versions that differ, a kubelet whose minor version is not the API
   * server's ([apiServer], null until read), a machine that is not running or not ready, a clock
   * that is not in sync, a disk or a volume that fails, an upgrade staged, a restart lately.
   */
  fun findings(machines: List<FleetSubject>, apiServer: String?): List<FleetFinding> {
    val out = mutableListOf<FleetFinding>()
    drift(machines)?.let { out += FleetFinding.TalosDrift(it, upgrading(machines)) }
    val serverMinor = apiServer?.let(::minor)
    for (m in machines) {
      val h = m.health
      if (h != null) {
        if (!h.running) out += FleetFinding.Stage(m.name, h.stage.orEmpty(), h.statusSince)
        if (h.ready == false && h.unmet.isNotEmpty()) out += FleetFinding.Unmet(m.name, h.unmet)
        if (h.timeOff) out += FleetFinding.TimeNotSynced(m.name, h.timeSince)
        h.diskFaults.forEach { out += FleetFinding.Disk(m.name, it) }
        h.volumeFaults.forEach { out += FleetFinding.Volume(m.name, it) }
        h.stagedUpgrade?.let { out += FleetFinding.StagedUpgrade(m.name, it) }
      }
      m.restarted?.let { out += FleetFinding.Restarted(m.name, it) }
      val kubeletMinor = minor(m.kubelet)
      if (apiServer != null && serverMinor != null && kubeletMinor != null && kubeletMinor != serverMinor) {
        out += FleetFinding.KubeletSkew(m.name, m.kubelet, apiServer, serverMinor - kubeletMinor, supportedSkew(kubeletMinor))
      }
    }
    return out
  }

  /**
   * What on [machines] needs a person, for Now: the disks that fail their own check, the volumes
   * that failed over [STAGE_GRACE] ago, a clock out of sync for over [TIME_GRACE], a machine out
   * of the running stage for over [STAGE_GRACE] (what the machine does not date is not listed, a
   * volume or a stage), and Talos versions that differ while nothing
   * is being upgraded: every machine runs, none has an upgrade staged, and none changed state in
   * the last [DRIFT_GRACE].
   */
  fun attention(machines: List<FleetSubject>, now: Instant): List<AttentionItem> {
    val out = mutableListOf<AttentionItem>()
    for (m in machines.sortedBy { it.name }) {
      val h = m.health ?: continue
      if (h.diskFaults.isNotEmpty()) out += TalosItem.Disk(m.name, m.address, h.diskFaults)
      val volumes = h.volumeFaults.filter { v -> v.since?.let { Duration.between(Instant.parse(it), now) >= STAGE_GRACE } == true }
      if (volumes.isNotEmpty()) out += TalosItem.Volume(m.name, m.address, volumes)
      if (h.timeOff && (h.timeSince == null || Duration.between(h.timeSince, now) >= TIME_GRACE)) out += TalosItem.Time(m.name, m.address, h.timeSince?.toString())
      if (!h.running && h.statusSince != null && Duration.between(h.statusSince, now) >= STAGE_GRACE) out += TalosItem.Stage(m.name, m.address, h.stage.orEmpty(), h.statusSince.toString())
    }
    val versions = drift(machines)
    val settled = machines.mapNotNull { it.health }.all { it.running && it.stagedUpgrade == null && (it.statusSince == null || Duration.between(it.statusSince, now) >= DRIFT_GRACE) }
    if (versions != null && settled) out += TalosItem.Drift(versions.map { it.first }, versions.map { it.second })
    return out
  }

  /** What is found on the machine named [name] by itself, reached at [address], for its page. */
  fun of(name: String, address: String?, health: MachineHealth?, restarted: Instant? = null): List<FleetFinding> = findings(listOf(FleetSubject(name, address, null, "", health, restarted)), null)

  /** The Talos version of an installer [image], its tag; the image itself when it is named by a digest. */
  fun installs(image: String): String = image.takeIf { '@' !in it }?.substringAfterLast('/')?.substringAfter(':', "")?.ifEmpty { null } ?: image

  /** The Talos versions of [machines] with how many run each, the most common first; null when they all run the same, or none is known. */
  fun drift(machines: List<FleetSubject>): List<Pair<String, Int>>? =
    machines
      .mapNotNull { it.talosVersion?.takeIf { v -> v.isNotEmpty() } }
      .groupingBy { it }
      .eachCount()
      .takeIf { it.size > 1 }
      ?.toList()
      ?.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenByDescending { it.first })

  /** Whether a machine is in a stage of an upgrade or has one staged: versions that differ are then expected. */
  private fun upgrading(machines: List<FleetSubject>): Boolean = machines.mapNotNull { it.health }.any { it.stage in UPGRADE_STAGES || it.stagedUpgrade != null }

  /** The minor version of `v1.36.4`, 36; null for what does not read as a version. */
  fun minor(version: String): Int? = NUMBERS.find(version)?.groupValues?.get(2)?.toIntOrNull()

  /** "v1.14.6 on 2 machines, v1.14.5 on 1 machine". */
  fun versionCounts(versions: List<Pair<String, Int>>): Txt = versions.map { (version, n) -> plural(R.plurals.fleet_health_version_count, n, raw(version), n) }.joined(", ")

  /** How long something has lasted since [since]. */
  internal fun lasted(since: Instant, now: Instant): String = ObjectFacts.age(Duration.between(since, now).coerceAtLeast(Duration.ZERO))

  private val NUMBERS = Regex("""v?(\d+)\.(\d+)""")
}
