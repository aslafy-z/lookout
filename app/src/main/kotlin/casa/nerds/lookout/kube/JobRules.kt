package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What a Job decides from how its pods end, apart from its number of tries: the failures that end it, or one index of it,
 * at once, those it does not count (`podFailurePolicy`), and what is enough for it to succeed (`successPolicy`).
 */
internal object JobRules {
  /** The most runs of indexes listed: the odd ones of a Job of 10000 make 5000. */
  private const val RUNS = 20

  /** `backoffLimit` as the API server sets it for a Job that counts its tries by index: no limit. */
  private const val NO_LIMIT = "2147483647"

  /** What [job] does when a pod fails, a line for each rule in their order: the first that fits is the one applied. Null without rules. */
  fun onFailure(job: JsonObject): Txt? = job.list("spec", "podFailurePolicy", "rules").map(::said).ifEmpty { null }?.joined("\n")

  /** What is enough for [job] to succeed before all of its indexes do, a line for each way. Null when all have to. */
  fun enough(job: JsonObject): Txt? =
    job
      .list("spec", "successPolicy", "rules")
      .mapNotNull { rule ->
        val of = rule.text("succeededIndexes")?.let(::indexes)
        val count = rule.text("succeededCount")
        when {
          of != null && count != null -> txt(R.string.job_enough_of, count, of)
          of != null -> txt(R.string.job_enough_indexes, of)
          count != null -> txt(R.string.job_enough_count, count)
          else -> null
        }
      }
      .ifEmpty { null }
      ?.joined("\n")

  /** How many tries [job] has in all; null when it counts them by index only. */
  fun tries(job: JsonObject): String? = job.text("spec", "backoffLimit")?.takeUnless { it == NO_LIMIT }

  /** Whether [more] failed pods end [job]. Not told when it leaves some exit codes uncounted: a pod asked to stop may end with one. */
  fun lastTry(job: JsonObject, more: Int = 1): Boolean {
    val limit = tries(job)?.toIntOrNull() ?: return false
    if (job.list("spec", "podFailurePolicy", "rules").any { it.text("action") == "Ignore" && it.at("onExitCodes") != null }) return false
    return (job.text("status", "failed")?.toIntOrNull() ?: 0) + more > limit
  }

  /**
   * What [job] loses when its [pod] is evicted, one of [together]; null when it does not count it.
   * The first rule on a pod put out is the one that applies: one before it on exit codes may too, by
   * how the pod stops.
   */
  fun evicted(job: JsonObject, pod: JsonObject, together: Int): JobCost? {
    val rule = job.list("spec", "podFailurePolicy", "rules").firstOrNull { r -> r.list("onPodConditions").any { it.text("type") == DISRUPTED && (it.text("status") ?: "True") == "True" } }
    val ofIndex = job.text("spec", "backoffLimitPerIndex")?.toIntOrNull()
    val failedOfIndex = pod.text("metadata", "annotations", INDEX_FAILURES)?.toIntOrNull() ?: 0
    return when {
      rule.text("action") == "Ignore" -> null
      rule.text("action") == "FailJob" -> JobCost.POLICY
      lastTry(job, together) -> JobCost.LAST
      rule.text("action") == "FailIndex" || (ofIndex != null && failedOfIndex >= ofIndex) -> JobCost.INDEX
      else -> JobCost.TRY
    }
  }

  /** [listed] as the status writes indexes, "1,3-5", spaced out, the first [RUNS] of them. */
  fun indexes(listed: String): String? =
    listed.split(',').filter { it.isNotBlank() }.ifEmpty { null }?.let { runs -> runs.take(RUNS).joinToString(", ") { it.trim() } + if (runs.size > RUNS) ", …" else "" }

  private fun said(rule: JsonElement): Txt {
    val on = rule.at("onExitCodes")?.let(::codes) ?: rule.list("onPodConditions").mapNotNull(::condition).joined(", ")
    return when (val action = rule.text("action")) {
      "FailJob" -> txt(R.string.job_rule_fail, on)
      "FailIndex" -> txt(R.string.job_rule_fail_index, on)
      "Ignore" -> txt(R.string.job_rule_ignore, on)
      "Count" -> txt(R.string.job_rule_count, on)
      else -> raw("$action: ") + on
    }
  }

  /** A condition is met when it is True, unless the rule asks for another status. */
  private fun condition(on: JsonElement): Txt? {
    val type = on.text("type") ?: return null
    val status = on.text("status") ?: "True"
    return if (status != "True") raw("$type=$status") else if (type == DISRUPTED) txt(R.string.job_rule_disruption) else raw(type)
  }

  private fun codes(on: JsonElement): Txt {
    val values = on.list("values").mapNotNull { it.text() }.joinToString(", ")
    val said = txt(if (on.text("operator") == "NotIn") R.string.job_rule_other_codes else R.string.job_rule_codes, values)
    return on.text("containerName")?.let { txt(R.string.job_rule_codes_of, said, it) } ?: said
  }

  /** The annotation that carries how many pods of its index failed before this one. */
  private const val INDEX_FAILURES = "batch.kubernetes.io/job-index-failure-count"

  /** The condition of a pod its cluster puts out: a drain, an eviction, a preemption. */
  private const val DISRUPTED = "DisruptionTarget"
}
