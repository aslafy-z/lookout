package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * A disk of a machine as its kubelet measures it to decide whether to put pods out: what is not
 * [availableBytes] is in use, the blocks kept for root included. [fullSince] is the first read of
 * those that found it at [WARN] % or more without a break.
 */
data class NodeDisk(val capacityBytes: Long, val availableBytes: Long, val inodes: Long? = null, val inodesFree: Long? = null, val fullSince: Instant? = null) {
  val usedBytes: Long
    get() = (capacityBytes - availableBytes).coerceAtLeast(0)

  /** What is in use, 0 to 100. */
  val percent: Double
    get() = usedBytes * 100.0 / capacityBytes

  /** What is used of the inodes, 0 to 100; null where the filesystem counts none. */
  val inodePercent: Double?
    get() = if (inodes != null && inodesFree != null && inodes > 0) (inodes - inodesFree) * 100.0 / inodes else null

  val nearlyFull: Boolean
    get() = percent >= WARN || (inodePercent ?: 0.0) >= FULL

  /** Too close to the end to wait for a second read. */
  private val full: Boolean
    get() = percent >= FULL || (inodePercent ?: 0.0) >= FULL

  /** Whether at [now] it is to be told: the kubelet removes unused images on its own from [WARN] %, so one that has just passed it may go back down. */
  fun tellsAt(now: Instant): Boolean = full || fullSince != null && Duration.between(fullSince, now) >= HOLDS

  companion object {
    /** Where the kubelet starts to remove images by itself, unless it is told otherwise. */
    const val WARN = 85.0

    /** Where it puts pods out, unless it is told otherwise. */
    const val FULL = 90.0

    private val HOLDS: Duration = Duration.ofMinutes(4)
  }
}

/**
 * The disks of a machine: [main] holds the volumes and the logs of its pods, [images] the images
 * where they have a disk of their own. [pressed] is whether its kubelet reported DiskPressure then.
 */
data class NodeDisks(val main: NodeDisk, val images: NodeDisk? = null, val pressed: Boolean = false) {
  /** The one closest to its end, by its bytes or its inodes: one nearly full before one that is not. */
  val fullest: NodeDisk
    get() = listOfNotNull(main, images).maxWith(compareBy<NodeDisk> { it.nearlyFull }.thenBy { maxOf(it.percent, it.inodePercent ?: 0.0) })

  /** Under pressure with room again: the kubelet keeps the condition a while (5 min unless told otherwise) after the last read that found it short. */
  val spaceIsBack: Boolean
    get() = pressed && listOfNotNull(main, images).all { it.percent < BACK && (it.inodePercent ?: 0.0) < BACK }

  companion object {
    /** What the kubelet brings a disk down to when it removes images, unless it is told otherwise. */
    private const val BACK = 80.0

    /** What the kubelet says in [summary] of its disks; null when it does not measure them. */
    fun of(summary: StatsSummary): NodeDisks? {
      val main = disk(summary.node.fs) ?: return null
      // The images on the main disk are told as that same filesystem.
      val images = disk(summary.node.runtime?.imageFs)?.takeIf { it.capacityBytes != main.capacityBytes || it.inodes != main.inodes }
      return NodeDisks(main, images)
    }

    /** [read] at [at], each disk with the first of the reads that found it nearly full, from those [before] it. */
    fun since(read: Map<String, NodeDisks>, before: Map<String, NodeDisks>, at: Instant): Map<String, NodeDisks> {
      fun NodeDisk.dated(old: NodeDisk?) = if (nearlyFull) copy(fullSince = old?.fullSince ?: at) else this
      return read.mapValues { (node, disks) -> disks.copy(main = disks.main.dated(before[node]?.main), images = disks.images?.dated(before[node]?.images)) }
    }

    private fun disk(fs: NodeFs?): NodeDisk? {
      val capacity = fs?.capacityBytes?.takeIf { it > 0 } ?: return null
      return NodeDisk(capacity, fs.availableBytes ?: return null, fs.inodes, fs.inodesFree)
    }
  }
}

/** How full a disk of a machine is as Now tells it, [ofImages] when it is the one of the images alone, [back] when a pressure is about to end ([NodeDisks.spaceIsBack]). */
@Serializable
data class DiskFill(val percent: Int, val leftBytes: Long, val inodePercent: Int? = null, val ofImages: Boolean = false, val back: Boolean = false) {
  val nearlyFull: Boolean
    get() = percent >= NodeDisk.WARN || (inodePercent ?: 0) >= NodeDisk.FULL
}
