package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/**
 * The pods of a workload that machines short of memory or disk stopped, one after the other: another
 * takes the place of each at once, so that the workload looks healthy between two of them.
 */
object Evictions {
  /** The pods of [pods] made in the day before [now] and evicted, the newest first: those of a ReplicaSet, as the other controllers delete theirs. */
  fun ofDay(pods: List<KubePod>, now: Instant): List<KubePod> {
    val from = now.minus(Duration.ofDays(1))
    return pods
      .filter { it.status.reason == KubePod.EVICTED && it.replaced }
      .mapNotNull { pod -> pod.metadata.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }?.takeIf { it > from }?.let { pod to it } }
      .sortedByDescending { it.second }
      .map { it.first }
  }

  /** The workloads of [pods] with [AGAIN] pods or more [ofDay], the most evicted first. */
  fun again(pods: List<KubePod>, now: Instant): List<AttentionItem.EvictedAgain> =
    ofDay(pods, now)
      .groupBy { it.workload }
      .filterValues { it.size >= AGAIN }
      .map { (workload, evicted) -> AttentionItem.EvictedAgain(workload, evicted.size) }
      .sortedWith(compareByDescending<AttentionItem.EvictedAgain> { it.count }.thenBy { it.workload.namespace }.thenBy { it.workload.name })

  /** How many of [pods] were evicted [ofDay], and the [cause] of the last; null without any. */
  fun said(pods: List<KubePod>, now: Instant): Txt? {
    val evicted = ofDay(pods, now).ifEmpty { return null }
    return joined("\n", plural(R.plurals.evicted_in_day, evicted.size, evicted.size), cause(evicted.first().status.message))
  }

  /**
   * Why the kubelet evicted a pod, from its [message]: what the machine was short of, and the container that used
   * the most over what it asks for; else the limit on disk space that the pod went past. Another sentence is told as it is.
   */
  fun cause(message: String?): Txt? {
    val said = message?.trim()?.ifEmpty { null } ?: return null
    fun part(pattern: Regex) = pattern.find(said)?.groupValues
    part(CONTAINER_LIMIT)?.let { (_, container, limit) -> return txt(R.string.evicted_container_limit, container, limit) }
    part(POD_LIMIT)?.let { (_, limit) -> return txt(R.string.evicted_pod_limit, limit) }
    part(VOLUME_LIMIT)?.let { (_, volume, limit) -> return txt(R.string.evicted_volume_limit, volume, limit) }
    val short = SHORT_OF[part(LOW)?.get(1) ?: part(CONDITION)?.get(1)] ?: return raw(said)
    val used = USED.findAll(said).map { it.groupValues }.maxByOrNull { ContainerResources.quantity(it[2]) ?: 0.0 }?.let { (_, container, use, asks) -> usedBy(container, use, asks) }
    return joined(" · ", txt(short), used)
  }

  private fun usedBy(container: String, use: String, asks: String): Txt {
    val used = ContainerResources.quantity(use)?.let { ContainerResources.showUse(ContainerResources.MEMORY, it) } ?: use
    return if (ContainerResources.quantity(asks) == 0.0) txt(R.string.evicted_used_none, container, used) else txt(R.string.evicted_used, container, used, asks)
  }

  /** This many pods of one workload evicted in a day are no accident: what takes the place of the last goes the same way. */
  const val AGAIN = 3

  /** The sentences of the kubelet's eviction manager (`pkg/kubelet/eviction/helpers.go`). */
  private val LOW = Regex("""node was low on resource: ([\w-]+)""")
  private val CONDITION = Regex("""node had condition: \[(\w+)""")
  private val USED = Regex("""Container (\S+) was using (\S+), request is (\S+),""")
  private val CONTAINER_LIMIT = Regex("""Container (\S+) exceeded its local ephemeral storage limit "([^"]+)"""")
  private val POD_LIMIT = Regex("""Pod ephemeral local storage usage exceeds the total limit of containers (\w+)""")
  private val VOLUME_LIMIT = Regex("""Usage of EmptyDir volume "([^"]+)" exceeds the limit "([^"]+)"""")

  /** What a machine lacks, by the resource the kubelet names or by the condition of the node. */
  private val SHORT_OF =
    mapOf(
      "memory" to R.string.evicted_memory,
      "MemoryPressure" to R.string.evicted_memory,
      "ephemeral-storage" to R.string.evicted_disk,
      "DiskPressure" to R.string.evicted_disk,
      "inodes" to R.string.evicted_inodes,
      "pids" to R.string.evicted_pids,
      "PIDPressure" to R.string.evicted_pids,
    )
}
