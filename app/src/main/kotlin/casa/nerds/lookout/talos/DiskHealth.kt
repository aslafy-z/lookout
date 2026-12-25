package casa.nerds.lookout.talos

import androidx.annotation.PluralsRes
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One line of the SMART table of a SATA disk: [raw] is the count behind it, [failing] says that its value fell to its limit. */
@Serializable
data class SmartAttribute(val id: Int = 0, val name: String = "", @SerialName("raw_value") val raw: Long = 0, val failing: Boolean = false)

/**
 * The spec of a SMARTStatus, which Talos writes from 1.15 for each disk that answers, under the
 * name of its Disk, when the machine configuration has a DiskSMARTConfig. Talos leaves out a
 * figure that is zero. [healthy] is its verdict: no critical [warning] on NVMe, no attribute that
 * foretells a failure at its limit on SATA.
 */
@Serializable
data class SmartSpec(
  @SerialName("dev_path") val devPath: String = "",
  @SerialName("dev_type") val devType: String = "",
  val healthy: Boolean = true,
  @SerialName("power_state") val powerState: String? = null,
  val temperature: Int = 0,
  @SerialName("power_on_hours") val powerOnHours: Long = 0,
  @SerialName("percent_used") val percentUsed: Int = 0,
  @SerialName("critical_warning") val warning: Int = 0,
  @SerialName("media_errors") val mediaErrors: Long = 0,
  val attributes: List<SmartAttribute> = emptyList(),
) {
  /** The name of the disk, which is the id of this resource and of its Disk. */
  val disk: String
    get() = devPath.removePrefix("/dev/")

  /** What is wrong with the disk, or null when it is healthy. Its temperature comes and goes and foretells nothing: it is named only when nothing else is at its limit. */
  val fault: DiskFault?
    get() = if (healthy) null else attributes.filter { it.failing }.let { at -> DiskFault(disk, warning, at.filterNot { it.id in TEMPERATURES }.ifEmpty { at }.map { it.name }) }

  /** What the disk tells of its wear, the figures that foretell a failure first; what is its [fault] is left to it. */
  fun facts(): List<Txt> = buildList {
    fun count(@PluralsRes words: Int, n: Long) {
      if (n > 0) add(plural(words, n.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), n))
    }
    fun raw(id: Int): Long = attributes.firstOrNull { it.id == id }?.raw ?: 0
    count(R.plurals.disk_reallocated, raw(REALLOCATED))
    count(R.plurals.disk_pending, raw(PENDING))
    count(R.plurals.disk_unreadable, raw(UNREADABLE))
    count(R.plurals.disk_media_errors, mediaErrors)
    val blamed = fault?.attributes.orEmpty()
    attributes.filter { it.failing && it.name !in blamed }.forEach { add(txt(R.string.disk_fault_attribute, it.name)) }
    if (devType == NVME && (percentUsed > 0 || powerOnHours > 0)) add(txt(R.string.disk_life, percentUsed))
    if (temperature > 0) add(txt(R.string.disk_temperature, temperature))
    if (powerOnHours in 1..LONGEST) add(txt(R.string.disk_on_for, ObjectFacts.age(Duration.ofHours(powerOnHours))))
    if (powerState == STANDBY) add(txt(R.string.disk_standby))
  }
}

private const val NVME = "nvme"
private const val STANDBY = "standby"

/** The attributes whose raw count says that sectors are lost, whatever their limit. */
private const val REALLOCATED = 5
private const val PENDING = 197
private const val UNREADABLE = 198

/** The attributes that tell how warm the disk is, or its air. */
private val TEMPERATURES = setOf(190, 194)

/** Forty years, in hours: some SATA disks pack other figures beside the hours. */
private const val LONGEST = 40L * 365 * 24

/**
 * What makes the disk [disk] fail its own check: the bits of the critical [warning] of an NVMe
 * disk, or the SATA [attributes] at their limit. It holds no figure that moves, so a disk that
 * goes on failing for the same cause stays the same fault.
 */
@Serializable
data class DiskFault(val disk: String, val warning: Int = 0, val attributes: List<String> = emptyList()) {
  /** What tells this fault from another, on any machine: the temperature counts only when it is the whole of it. */
  val key: String
    get() = (listOf(disk, "${(warning and TEMPERATURE.inv()).takeIf { it != 0 } ?: warning}") + attributes).joinToString(":")

  /** It takes no write any more: what runs on it stops now, not one day. */
  val readOnly: Boolean
    get() = warning and READ_ONLY != 0

  /** The causes alone, where the disk is named beside them. */
  fun causes(): Txt {
    val told = WARNINGS.filter { (bit, _) -> warning and bit != 0 }.map { (_, words) -> txt(words) } + attributes.map { txt(R.string.disk_fault_attribute, it) }
    return told.ifEmpty { listOf(txt(R.string.disk_fault_other)) }.joined(", ")
  }

  fun line(): Txt = txt(R.string.disk_fails, disk, causes())
}

private const val READ_ONLY = 8
private const val TEMPERATURE = 2

/** The critical warnings of an NVMe disk by their bit, the worst first. */
private val WARNINGS =
  listOf(
    READ_ONLY to R.string.disk_fault_read_only,
    4 to R.string.disk_fault_reliability,
    1 to R.string.disk_fault_spare,
    TEMPERATURE to R.string.disk_fault_temperature,
    16 to R.string.disk_fault_backup,
    32 to R.string.disk_fault_memory,
  )
