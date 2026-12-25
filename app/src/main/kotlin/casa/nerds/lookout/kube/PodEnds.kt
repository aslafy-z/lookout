package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/** Why a pod is not in the cluster any more, [at] when it was put out, and the pod it made room for ([by]) when it is known. */
data class PodEnd(val said: Txt, val at: Instant?, val by: PodMeta? = null)

/**
 * What the cluster writes about a pod it puts out: the scheduler makes room for another, a taint sends it
 * away, its machine lacks memory or disk. It writes nothing of the kind about a pod that a person, a drain or
 * its own workload deleted. The API server keeps these events for an hour unless it is told otherwise.
 */
object PodEnds {
  private const val PREEMPTED = "Preempted"
  private const val MADE_ROOM = "Preempting"
  private const val TAINTED = "TaintManagerEviction"

  /** The reasons to ask events for. The kubelet makes room itself ([MADE_ROOM]) only for the static pods of its machine. */
  val ASKED = listOf(PREEMPTED, TAINTED, KubePod.EVICTED)

  private val REASONS = ASKED + MADE_ROOM

  /** Why the pod with [uid], or the last one of its name when that is not known, was put out, as [events] tell; [pods] hold the one it made room for. */
  fun of(events: Collection<KubeEvent>, uid: String?, pods: List<PodMeta>): PodEnd? {
    val last = events.filter { it.reason in REASONS && (uid.isNullOrEmpty() || it.involvedObject.uid == uid) }.maxByOrNull { it.lastSeen ?: Instant.MIN } ?: return null
    if (kept(last)) return null
    val by = preemptor(last, pods)
    val said =
      when (last.reason) {
        PREEMPTED -> node(last)?.let { if (by == null) txt(R.string.pod_end_room, it) else txt(R.string.pod_end_room_for, it, by.name) }
        MADE_ROOM -> txt(R.string.pod_end_critical)
        TAINTED -> txt(R.string.pod_end_taint)
        else -> Evictions.cause(last.message)
      }
    return PodEnd(said ?: raw(last.said.ifEmpty { last.reason.orEmpty() }), last.lastSeen, by)
  }

  /** Those of [events] that tell why a pod of a workload is gone: one whose whole name is as [names], and none of [there]. */
  fun among(events: Collection<KubeEvent>, names: Regex, there: Set<String>): List<KubeEvent> =
    events.filter { e -> e.reason in REASONS && !kept(e) && e.involvedObject.let { it.kind == "Pod" && it.uid !in there && names.matches(it.name.orEmpty()) } }

  /** Whether a pod of a workload with these [pods] may have been put out while its events are kept: the one that took its place is as young. */
  fun recent(pods: List<KubePod>, now: Instant): Boolean =
    pods.isEmpty() || pods.any { p -> p.metadata.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }?.isAfter(now.minus(KEPT)) == true }

  /** [event] with the name, found among [pods], of the pod that took the room: the scheduler writes its UID alone. */
  fun named(event: KubeEvent, pods: List<PodMeta>): KubeEvent {
    val by = preemptor(event, pods) ?: return event
    return event.copy(message = event.message?.replace(by.uid, by.name))
  }

  /** Whether [event] says that a pod about to be put out stays: its taint went, or it tolerates it by now. */
  private fun kept(event: KubeEvent): Boolean = event.reason == TAINTED && event.message.orEmpty().startsWith("Cancelling")

  private fun preemptor(event: KubeEvent, pods: List<PodMeta>): PodMeta? = room(event)?.let { (uid, _) -> pods.firstOrNull { it.uid == uid } }

  private fun node(event: KubeEvent): String? = room(event)?.let { (_, node) -> node }

  private fun room(event: KubeEvent): MatchResult.Destructured? = event.message?.takeIf { event.reason == PREEMPTED }?.let(ROOM::matchEntire)?.destructured

  /** The sentence of the scheduler (`pkg/scheduler/framework/preemption`). */
  private val ROOM = Regex("""Preempted by pod (\S+) on node (\S+)""")

  /** How long the API server keeps an event (`--event-ttl`). */
  private val KEPT = Duration.ofHours(1)
}
