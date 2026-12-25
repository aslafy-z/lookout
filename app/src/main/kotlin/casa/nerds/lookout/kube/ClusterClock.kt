package casa.nerds.lookout.kube

import java.time.Duration

/** The clock of the API server beside that of this device, which every age and wait shown is counted by. */
object ClusterClock {
  /** Less than the shortest wait Now gives something before it lists it. */
  private val APART: Duration = Duration.ofMinutes(2)

  /** What is told of a device whose clock is [ahead] of the server's, or behind when that is negative: nothing while they are close. */
  fun told(ahead: Duration?): List<AttentionItem.ClocksApart> = listOfNotNull(ahead?.takeIf { it.abs() >= APART }?.let { AttentionItem.ClocksApart(it.toMinutes()) })

  /** What [told] says of the server [kube] reads. */
  suspend fun read(kube: KubeClient): List<AttentionItem.ClocksApart> = told(kube.ahead())
}
