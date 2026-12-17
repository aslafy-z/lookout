package casa.nerds.lookout.page

import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodDeletion
import casa.nerds.lookout.text.Txt
import java.time.Instant

/**
 * The state a page's headline carries as a glyph before its words. Only a state that is not as
 * expected has one: a page that is fine shows its words alone.
 */
enum class PageHealth {
  /** Answers and asks for a look: the amber "!" circle. */
  WARN,

  /** Broken, needs a person: the red "×" circle. */
  FAIL,

  /** Under way, not settled yet: the blue ring. */
  PENDING;

  companion object {
    /**
     * The state of a headline: [set] when its source tells it (a pod stuck terminating asks for a
     * look), else broken when a [problem] stands under it in the failing color, else under way
     * while something is [underWay].
     */
    fun of(set: PageHealth?, problem: Txt?, underWay: Boolean = false): PageHealth? = set ?: FAIL.takeIf { problem != null } ?: PENDING.takeIf { underWay }

    /**
     * An object other than a pod being deleted since [since]: under way, then a look once it has
     * waited past [Attention.DELETION_GRACE] and finalizers still [held] it.
     */
    fun deletion(since: Instant, held: Boolean, now: Instant): PageHealth = if (held && since.isBefore(now.minus(Attention.DELETION_GRACE))) WARN else PENDING

    /** A pod still starting (pending, or running with a container not ready yet) or being deleted. */
    fun underWay(pod: KubePod, now: Instant): Boolean {
      if (pod.metadata.deletionTimestamp != null) return !PodDeletion.stuck(pod, now)
      val (ready, of) = pod.readyContainers
      return pod.status.phase == "Pending" || (pod.status.phase == "Running" && ready < of)
    }
  }
}
