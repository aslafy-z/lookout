package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.text.Txt
import java.io.IOException
import java.time.Instant

/** What a node autoscaler said last about a pod that waits for a node: [coming] when it adds one for it, else why it does not. */
data class ScaleUpWord(val coming: Boolean, val said: Txt)

/** The events node autoscalers write on a pod the scheduler cannot place, put in plain words by the module of each. */
object ScaleUpEvents {
  /** Whether [event] is one of the autoscalers' about a pod waiting for a node. */
  fun isScaleUp(event: KubeEvent): Boolean = said(event.reason, event.message) != null

  /** The newest of the autoscalers' events among [events], the events of one pod; null when they wrote none. */
  fun last(events: Collection<KubeEvent>): KubeEvent? = events.filter(::isScaleUp).maxByOrNull { it.lastSeen ?: Instant.MIN }

  /** The newest autoscaler event of each pod of [events], by its namespace and name, as `reason: message`: what Now keeps of it. */
  fun lastOfPods(events: Collection<KubeEvent>): Map<Pair<String, String>, String> =
    events
      .filter { it.involvedObject.kind == "Pod" && isScaleUp(it) }
      .groupBy { it.involvedObject.namespace.orEmpty() to it.involvedObject.name.orEmpty() }
      .mapValues { (_, list) -> list.maxBy { it.lastSeen ?: Instant.MIN }.let { "${it.reason}: ${it.message.orEmpty().trim()}" } }

  /** What a node autoscaler said last about [pod], one that waits for a node, read now; null when none wrote of it, or its events cannot be read. */
  suspend fun read(kube: KubeClient, pod: KubePod): ScaleUpWord? {
    val events =
      try {
        kube.eventsAbout(pod.metadata.namespace, "Pod", pod.metadata.name).items
      } catch (_: IOException) {
        return null
      }
    return last(EventFold.about(events, pod.metadata.uid))?.let { said(it.reason, it.message) }
  }

  /** What [kept], as [lastOfPods] keeps an event, says in words. */
  fun said(kept: String): ScaleUpWord? = said(kept.substringBefore(": "), kept.substringAfter(": ", ""))

  /** What the event [reason] with [message] says in words; null for one that is not the autoscalers'. */
  fun said(reason: String?, message: String?): ScaleUpWord? = reason?.let { IntegrationModules.scaleUp(it, message.orEmpty().trim()) }
}

/** The nodes a node autoscaler is taking away, told by the taint it puts on a node before it drains it. */
object NodeRemovals {
  /** The nodes of [nodes] being taken away, by name. */
  fun of(nodes: List<KubeNode>): Map<String, NodeRemoval> = nodes.mapNotNull { n -> by(n)?.let { n.metadata.name to NodeRemoval(n.metadata.name, it) } }.toMap()

  /** Which autoscaler takes [node] away, by its product name; null when none does. */
  fun by(node: KubeNode): String? = if (node.spec.taints.isEmpty()) null else IntegrationModules.removing(node.spec.taints.map { it.key })?.title
}
