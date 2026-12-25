package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant

/** When a machine last started: what it runs was cut off then, and nothing else in the cluster keeps it. */
object MachineStart {
  /** How long a restart is news. */
  val NEWS: Duration = Duration.ofDays(1)

  /** The start the kubelet tells in its [summary]; null for one that could not read it, which it writes as year 1. */
  fun of(summary: StatsSummary): Instant? = instant(summary.node.startTime)?.takeIf { it.isAfter(Instant.EPOCH) }

  /** [started] when it was a restart that is still news: a machine whose Node was [made] after it started for the first time. */
  fun restarted(started: Instant?, made: Instant?, now: Instant): Instant? =
    started?.takeIf { made != null && it.isAfter(made) && Duration.between(it, now) < NEWS }

  /** The later of two starts told by different reads: the other is of before a restart. */
  fun latest(one: Instant?, other: Instant?): Instant? = listOfNotNull(one, other).maxOrNull()
}
