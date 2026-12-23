package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ScaleUpWord
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** The events Cluster Autoscaler writes on a pod that waits for a node, TriggeredScaleUp and NotTriggerScaleUp, in plain words. */
internal object ClusterAutoscalerEvents {
  private const val TRIGGERED = "TriggeredScaleUp"
  private const val NOT_TRIGGERED = "NotTriggerScaleUp"

  /** A group of a scale-up as it is printed: `{ng-1 3->4 (max: 10)}`. */
  // Android's ICU regex wants a closing brace escaped too.
  private val GROUP = Regex("""\{(\S+) (\d+)->(\d+) \(max: (\d+)\)\}""")

  /** One reason of a NotTriggerScaleUp: `2 max node group size reached`. */
  private val COUNTED = Regex("""^(\d+) (.+)$""")

  /** The reasons given most, each with its words. */
  private val REASONS =
    listOf(
      "max node group size reached" to R.plurals.ca_reason_max_size,
      "didn't match Pod's node affinity/selector" to R.plurals.ca_reason_selector,
      "had untolerated taint" to R.plurals.ca_reason_taint,
      "in backoff after failed scale-up" to R.plurals.ca_reason_backoff,
      "Insufficient" to R.plurals.ca_reason_insufficient,
      "not ready for scale-up" to R.plurals.ca_reason_not_ready,
    )

  /** What the event [reason] with [message] says; null for one of another writer. */
  fun said(reason: String, message: String): ScaleUpWord? =
    when (reason) {
      TRIGGERED -> {
        val groups = GROUP.findAll(message).map { m -> txt(R.string.ca_group_growth, m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4]) }.toList()
        ScaleUpWord(true, txt(R.string.ca_adding, groups.ifEmpty { listOf(raw(message.substringAfter(": ", message))) }.joined(", ")))
      }
      NOT_TRIGGERED -> {
        val why = message.substringAfter(": ", message)
        val parts =
          if (why == "max total nodes in cluster reached") listOf(txt(R.string.ca_reason_cluster_max))
          else
            why.split(", ").filter { it.isNotBlank() }.map { part ->
              val m = COUNTED.find(part.trim())
              val n = m?.groupValues?.get(1)?.toIntOrNull()
              val words = m?.groupValues?.get(2)?.let { w -> REASONS.firstOrNull { it.first in w } }
              if (n != null && words != null) plural(words.second, n, n, m.groupValues[2]) else raw(part.trim())
            }
        ScaleUpWord(false, txt(R.string.ca_not_adding, parts.ifEmpty { listOf(raw(message)) }.joined(", ")))
      }
      else -> null
    }
}
