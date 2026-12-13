package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/** What a condition says of its object, ranked: what breaks it first, what is fine last. */
enum class Verdict {
  BROKEN,
  LOOK,
  WAITING,
  INFO,
  FINE;

  /** Whether the condition asks for nothing and folds with the others that are fine. */
  val quiet: Boolean
    get() = this == INFO || this == FINE
}

/**
 * A condition read for a person: its [verdict] from its type's polarity (Ready False is broken,
 * MemoryPressure False is fine), its [state] in words, and when it last changed.
 */
data class ConditionReading(val type: String, val status: String, val verdict: Verdict, val state: Txt, val reason: String?, val message: String?, val since: Instant?)

object ConditionReadings {
  /** Every condition of an object, those that ask for a person first, the newest change first within a rank. */
  fun of(conditions: List<Condition>): List<ConditionReading> = conditions.map(::read).sortedWith(compareBy<ConditionReading> { it.verdict.ordinal }.thenByDescending { it.since ?: Instant.EPOCH })

  fun read(c: Condition): ConditionReading {
    val name = humanize(c.type)
    val negative = NEGATIVE.containsMatchIn(c.type)
    val verdict =
      when {
        c.neutral -> Verdict.INFO
        c.type in INFO_TYPES -> Verdict.INFO
        c.status != "True" && c.status != "False" -> Verdict.WAITING
        c.type in UNDER_WAY_TYPES -> if (c.status == "True") Verdict.WAITING else Verdict.FINE
        c.type == "Issuing" -> if (c.status == "True") Verdict.WAITING else if (c.reason == "Failed") Verdict.LOOK else Verdict.FINE
        (if (negative) c.status == "False" else c.status == "True") -> Verdict.FINE
        c.type in MAIN_TYPES || c.type == "Failed" || (c.type == "Progressing" && c.reason == "ProgressDeadlineExceeded") -> Verdict.BROKEN
        else -> Verdict.LOOK
      }
    val state =
      when {
        c.status != "True" && c.status != "False" -> txt(R.string.condition_unknown, name)
        c.type == "Unused" -> if (c.status == "True") raw(name) else txt(R.string.condition_in_use)
        c.type == "Progressing" && c.status == "True" && c.reason == "NewReplicaSetAvailable" -> txt(R.string.condition_rolled_out)
        c.status == "True" -> raw(name)
        negative && c.type.endsWith("Unavailable") -> raw(name.replace("unavailable", "available").replace("Unavailable", "Available"))
        negative || c.type in UNDER_WAY_TYPES -> if (words(c.type).size == 1) txt(R.string.object_not_condition, lower(name)) else txt(R.string.condition_no, lower(name))
        words(c.type).size == 1 -> txt(R.string.object_not_condition, lower(name))
        else -> txt(R.string.condition_answer_no, name)
      }
    return ConditionReading(c.type, c.status, verdict, state, c.reason, c.message, c.since)
  }

  /** `PIDPressure` as `PID pressure`, `KubernetesAPIApprovalPolicyConformant` as `Kubernetes API approval policy conformant`. */
  fun humanize(type: String): String =
    words(type).mapIndexed { i, w -> if (i == 0 || isAcronym(w)) w else w.lowercase() }.joinToString(" ").replaceFirstChar { it.uppercase() }

  private fun words(type: String): List<String> = type.split(SPLIT).filter { it.isNotEmpty() }

  private fun isAcronym(w: String) = w.length > 1 && w.all { it.isUpperCase() || it.isDigit() }

  private fun lower(name: String): String = name.split(" ").let { ws -> (listOf(ws[0].let { if (isAcronym(it)) it else it.lowercase() }) + ws.drop(1)).joinToString(" ") }

  private val SPLIT = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")

  /** Named after a problem: fine when False. */
  private val NEGATIVE = Regex("Problem|Unhealthy|Pressure|Deadlock|Unavailable|Fail|Readonly|Degraded|Stalled|Error|NoPodsMatched|Unsupported|LowConfidence|^Unused$")

  /** The condition that says whether an object of its kind works: broken when it does not hold. */
  private val MAIN_TYPES = setOf("Ready", "Available", "Healthy", "Synced", "Established")

  /** True while the controller works on it, False once it settled (Flux). */
  private val UNDER_WAY_TYPES = setOf("Reconciling")

  /** Facts that ask nothing of a person, whichever way they hold. */
  private val INFO_TYPES = setOf("KubernetesAPIApprovalPolicyConformant", "ScalingLimited")
}
