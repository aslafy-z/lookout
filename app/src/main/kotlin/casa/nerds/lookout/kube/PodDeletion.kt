package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/**
 * A pod asked to go, as Now lists it and as its page says it: one rule for both. Its deletion
 * timestamp is the end of its grace period, so the request was that long before it.
 */
object PodDeletion {

  /** The end of [pod]'s grace period; null for a pod not asked to go. */
  fun ends(pod: KubePod): Instant? = pod.metadata.deletionTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** When [pod] was asked to go; null for a pod not asked to go. */
  fun asked(pod: KubePod): Instant? = ends(pod)?.minusSeconds(pod.metadata.deletionGracePeriodSeconds ?: 0)

  /** Whether [pod] is still there [Attention.DELETION_GRACE] past the end of its grace period: Now lists it, its page marks it. */
  fun stuck(pod: KubePod, now: Instant): Boolean = ends(pod)?.let { it < now.minus(Attention.DELETION_GRACE) } ?: false

  /** Since when [pod] is terminating and, once its grace period is over, the finalizers that hold it. */
  fun said(pod: KubePod, now: Instant): Txt? {
    val ends = ends(pod) ?: return null
    val length = ObjectFacts.age(Duration.between(asked(pod), now))
    val held = pod.metadata.finalizers.takeIf { now.isAfter(ends) }.orEmpty()
    return if (held.isEmpty()) txt(R.string.pod_terminating, length) else plural(R.plurals.pod_terminating_held, held.size, length, held.joinToString())
  }
}
