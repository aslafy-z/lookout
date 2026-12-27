package casa.nerds.lookout.kube

import java.io.IOException
import java.time.Duration
import java.time.Instant

/** The clock of the API server beside that of this device, which every age and wait shown is counted by. */
object ClusterClock {
  /** A smaller gap changes little in what is shown. */
  private val APART: Duration = Duration.ofMinutes(2)

  /** When this device [sent] a request and [received] its answer, and how the server [dated] it, in ms since 1970. */
  data class Answer(val sent: Long, val dated: Long, val received: Long)

  /**
   * What an [answer] tells: nothing while the clocks are close. The server dates it after it was sent and
   * before it was received, so a slow answer, or a device that sleeps meanwhile, does not count as a gap.
   */
  fun told(answer: Answer?): List<AttentionItem.ClocksApart> {
    val ahead = Duration.ofMillis(answer?.run { maxOf(sent - dated, 0L) - maxOf(dated - received, 0L) } ?: 0L)
    return if (ahead.abs() >= APART) listOf(AttentionItem.ClocksApart(ahead.toMinutes())) else emptyList()
  }

  /** The time of the server [kube] reads, for what is compared with the times its cluster wrote; that of this device when the server does not tell. */
  suspend fun now(kube: KubeClient): Instant =
    try {
      kube.dated()?.let { Instant.ofEpochMilli(it.dated) }
    } catch (_: IOException) {
      null
    } ?: Instant.now()

  /** What [told] says of the server [kube] reads. */
  suspend fun read(kube: KubeClient): List<AttentionItem.ClocksApart> = told(kube.dated())
}
