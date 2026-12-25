package casa.nerds.lookout.page

import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.MachineRank
import casa.nerds.lookout.kube.PodDeletion
import casa.nerds.lookout.text.Txt
import java.time.Instant

/**
 * The state a page carries as a glyph beside its name, on every tab. Only a state that is not as
 * expected has one: a page that is fine shows its name alone.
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
     * The state of an object: [set] when its source tells it (a pod stuck terminating asks for a
     * look), else broken when a [problem] stands under it in the failing color, else under way
     * while something is [underWay].
     */
    fun of(set: PageHealth?, problem: Txt?, underWay: Boolean = false): PageHealth? = set ?: FAIL.takeIf { problem != null } ?: PENDING.takeIf { underWay }

    /** The state of a machine whose Node tells [health]: that of its row in Machines ([rank]) when it is worse. */
    fun machine(health: PageHealth?, rank: MachineRank?): PageHealth? =
      when (rank) {
        MachineRank.DOWN,
        MachineRank.ALERT -> FAIL
        MachineRank.LOOK -> health ?: WARN
        MachineRank.REBOOTING,
        MachineRank.JOINING -> PENDING
        MachineRank.FINE,
        null -> health
      }

    /** What the name of a page carries: broken while a [critical] alert is about its object, else the object's own [health]. */
    fun beside(health: PageHealth?, critical: Boolean): PageHealth? = if (critical) FAIL else health

    /**
     * An object other than a pod being deleted since [since]: under way, then a look once it has
     * waited past [Attention.DELETION_GRACE] and finalizers still [held] it.
     */
    fun deletion(since: Instant, held: Boolean, now: Instant): PageHealth = if (held && since.isBefore(now.minus(Attention.DELETION_GRACE))) WARN else PENDING

    /** A pod still starting (pending, or running with a container not ready yet) or being deleted. */
    fun underWay(pod: KubePod, now: Instant): Boolean {
      if (pod.metadata.deletionTimestamp != null) return !PodDeletion.stuck(pod, now)
      val (ready, of) = pod.readyContainers
      return pod.status.phase == "Pending" || (pod.status.phase == "Running" && ready < of) || pod.heldOut
    }
  }
}
