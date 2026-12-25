package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlin.math.roundToInt

/**
 * The share of the last five minutes, 0 to 100, in which some process of a pod or of a machine
 * stood still for want of [cpu] time, of [memory] or of its [disk]: the pressure stall the kernel
 * counts, which a kubelet tells from Kubernetes 1.34 on. What a pod uses says nothing of it: one at
 * 3 % of its CPU may wait for a disk half of the time. [pod] names the one of several it was read of.
 */
data class Waits(val cpu: Double, val memory: Double, val disk: Double, val pod: String? = null) {
  val most: Double
    get() = maxOf(cpu, memory, disk)

  /** Whether it is worth a line where nobody asked. */
  val told: Boolean
    get() = most >= TOLD

  private val ranked: List<Pair<Int, Int>>
    get() = listOf(R.string.res_waits_disk to disk, R.string.res_waits_memory to memory, R.string.res_waits_cpu to cpu).map { (word, share) -> word to share.roundToInt() }.sortedByDescending { it.second }

  /** What it waits for the most: "disk 51 %". */
  val said: Txt
    get() = ranked.first().let { (word, share) -> if (share > 0) txt(word, share) else txt(R.string.res_waits_none) }

  /** What [said] is a share of, and what else it waits for; null when it waits for nothing. */
  val words: Txt?
    get() =
      if (most.roundToInt() == 0) null
      else (listOfNotNull(txt(R.string.res_waits_window), pod?.let(::raw)) + ranked.drop(1).filter { it.second > 0 }.map { (word, share) -> txt(word, share) }).joined(" \u00b7 ")

  companion object {
    private const val TOLD = 10.0

    /** What the kernel counted, as a kubelet tells it; null from one that does not. */
    fun of(cpu: StatsCpu?, memory: StatsMemory?, io: StatsIo?): Waits? {
      val shares = listOf(cpu?.psi, memory?.psi, io?.psi).map { it?.some?.avg300 }
      return if (shares.all { it == null }) null else shares.map { it ?: 0.0 }.let { (c, m, d) -> Waits(c, m, d) }
    }

    /** That of each pod of [summary], by `namespace/name`. */
    fun byPod(summary: StatsSummary): Map<String, Waits> = summary.pods.mapNotNull { p -> of(p.cpu, p.memory, p.io)?.let { "${p.podRef.namespace}/${p.podRef.name}" to it } }.toMap()

    /** That of the one of [pods] of [namespace] that waits the most, by what is known of each in [waits]. */
    fun most(waits: Map<String, Waits>, namespace: String, pods: List<String>): Waits? {
      val (pod, most) = pods.mapNotNull { p -> waits["$namespace/$p"]?.let { p to it } }.maxByOrNull { it.second.most } ?: return null
      return if (pods.size > 1) most.copy(pod = pod) else most
    }
  }
}
