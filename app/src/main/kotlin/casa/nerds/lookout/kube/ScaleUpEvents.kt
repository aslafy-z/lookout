package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/** What a node autoscaler said last about a pod that waits for a node: [coming] when it adds one for it, else why it does not. */
data class ScaleUpWord(val coming: Boolean, val said: Txt)

/**
 * The events Cluster Autoscaler and Karpenter write on a pod the scheduler cannot place:
 * TriggeredScaleUp and NotTriggerScaleUp (Cluster Autoscaler), Nominated and its own
 * FailedScheduling (Karpenter), put in plain words.
 */
object ScaleUpEvents {
  private const val TRIGGERED = "TriggeredScaleUp"
  private const val NOT_TRIGGERED = "NotTriggerScaleUp"
  private const val NOMINATED = "Nominated"
  private const val FAILED = "FailedScheduling"

  /** How Karpenter begins a FailedScheduling of its own; the scheduler's begins with a count of nodes. */
  private const val KARPENTER_FAILED = "Failed to schedule pod, "

  /** A group of a scale-up as Cluster Autoscaler prints it: `{ng-1 3->4 (max: 10)}`. */
  // Android's ICU regex wants a closing brace escaped too.
  private val GROUP = Regex("""\{(\S+) (\d+)->(\d+) \(max: (\d+)\)\}""")

  /** One reason of a NotTriggerScaleUp: `2 max node group size reached`. */
  private val COUNTED = Regex("""^(\d+) (.+)$""")

  /** The reasons Cluster Autoscaler gives most, each with its words. */
  private val REASONS =
    listOf(
      "max node group size reached" to R.plurals.ca_reason_max_size,
      "didn't match Pod's node affinity/selector" to R.plurals.ca_reason_selector,
      "had untolerated taint" to R.plurals.ca_reason_taint,
      "in backoff after failed scale-up" to R.plurals.ca_reason_backoff,
      "Insufficient" to R.plurals.ca_reason_insufficient,
      "not ready for scale-up" to R.plurals.ca_reason_not_ready,
    )

  /** Whether [event] is one of the autoscalers' about a pod waiting for a node. */
  fun isScaleUp(event: KubeEvent): Boolean =
    when (event.reason) {
      TRIGGERED, NOT_TRIGGERED, NOMINATED -> true
      FAILED -> event.message?.startsWith(KARPENTER_FAILED) == true
      else -> false
    }

  /** The newest of the autoscalers' events among [events], the events of one pod; null when they wrote none. */
  fun last(events: Collection<KubeEvent>): KubeEvent? = events.filter(::isScaleUp).maxByOrNull { it.lastSeen ?: Instant.MIN }

  /** The newest autoscaler event of each pod of [events], by its namespace and name, as `reason: message`: what Now keeps of it. */
  fun lastOfPods(events: Collection<KubeEvent>): Map<Pair<String, String>, String> =
    events
      .filter { it.involvedObject.kind == "Pod" && isScaleUp(it) }
      .groupBy { it.involvedObject.namespace.orEmpty() to it.involvedObject.name.orEmpty() }
      .mapValues { (_, list) -> list.maxBy { it.lastSeen ?: Instant.MIN }.let { "${it.reason}: ${it.message.orEmpty().trim()}" } }

  /** What [kept], as [lastOfPods] keeps an event, says in words. */
  fun said(kept: String): ScaleUpWord? = said(kept.substringBefore(": "), kept.substringAfter(": ", ""))

  /** What the event [reason] with [message] says in words; null for one that is not the autoscalers'. */
  fun said(reason: String?, message: String?): ScaleUpWord? {
    val text = message.orEmpty().trim()
    return when (reason) {
      TRIGGERED -> {
        val groups = GROUP.findAll(text).map { m -> txt(R.string.ca_group_growth, m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4]) }.toList()
        ScaleUpWord(true, txt(R.string.ca_adding, groups.ifEmpty { listOf(raw(text.substringAfter(": ", text))) }.joined(", ")))
      }
      NOT_TRIGGERED -> {
        val why = text.substringAfter(": ", text)
        val parts =
          if (why == "max total nodes in cluster reached") listOf(txt(R.string.ca_reason_cluster_max))
          else
            why.split(", ").filter { it.isNotBlank() }.map { part ->
              val m = COUNTED.find(part.trim())
              val n = m?.groupValues?.get(1)?.toIntOrNull()
              val words = m?.groupValues?.get(2)?.let { w -> REASONS.firstOrNull { it.first in w } }
              if (n != null && words != null) plural(words.second, n, n, m.groupValues[2]) else raw(part.trim())
            }
        ScaleUpWord(false, txt(R.string.ca_not_adding, parts.ifEmpty { listOf(raw(text)) }.joined(", ")))
      }
      NOMINATED -> ScaleUpWord(true, txt(R.string.kp_nominated, text.substringAfter(": ", text)))
      FAILED -> if (text.startsWith(KARPENTER_FAILED)) ScaleUpWord(false, txt(R.string.kp_not_adding, text.removePrefix(KARPENTER_FAILED))) else null
      else -> null
    }
  }
}

/** The nodes a node autoscaler is taking away, told by the taint it puts on a node before it drains it. */
object NodeRemovals {
  /** The taint Cluster Autoscaler puts on a node it scales down. */
  const val CLUSTER_AUTOSCALER_TAINT = "ToBeDeletedByClusterAutoscaler"

  /** The nodes of [nodes] being taken away, by name. */
  fun of(nodes: List<KubeNode>): Map<String, NodeRemoval> = nodes.mapNotNull { n -> by(n)?.let { n.metadata.name to NodeRemoval(n.metadata.name, it) } }.toMap()

  /** Which autoscaler takes [node] away, by its product name; null when none does. */
  fun by(node: KubeNode): String? =
    when {
      node.spec.taints.any { it.key == Karpenter.DISRUPTED_TAINT } -> "Karpenter"
      node.spec.taints.any { it.key == CLUSTER_AUTOSCALER_TAINT } -> "Cluster Autoscaler"
      else -> null
    }
}
