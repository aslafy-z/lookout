package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import java.time.Instant

/**
 * The pods of a workload that machines short of memory or disk stopped, one after the other: another
 * takes the place of each at once, so that the workload looks healthy between two of them.
 */
object Evictions {
  /** The pods of [pods] made in the day before [now] and evicted, the newest first: those of a ReplicaSet, as the other controllers delete theirs. */
  @Suppress("UNUSED_PARAMETER") fun ofDay(pods: List<KubePod>, now: Instant): List<KubePod> = emptyList()

  /** The workloads of [pods] with [AGAIN] pods or more [ofDay], the most evicted first. */
  @Suppress("UNUSED_PARAMETER") fun again(pods: List<KubePod>, now: Instant): List<AttentionItem.EvictedAgain> = emptyList()

  /** Why the kubelet evicted a pod, from its [message]: what the machine was short of, and the container that used more than it asks for. */
  @Suppress("UNUSED_PARAMETER") fun cause(message: String?): Txt? = null

  /** This many pods of one workload evicted in a day are no accident: what takes the place of the last goes the same way. */
  const val AGAIN = 3
}
