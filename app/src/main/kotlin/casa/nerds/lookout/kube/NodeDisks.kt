package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlinx.serialization.Serializable

/**
 * A disk of a machine as its kubelet measures it to decide whether to put pods out: what is not
 * [availableBytes] is in use, the blocks kept for root included. [evictsAt] is the percent in use
 * from which it does, unless it is told otherwise. [fullSince] is the first read of those that
 * found it [nearlyFull] without a break.
 */
data class NodeDisk(
  val capacityBytes: Long,
  val availableBytes: Long,
  val inodes: Long? = null,
  val inodesFree: Long? = null,
  val fullSince: Instant? = null,
  val evictsAt: Double = WITH_IMAGES,
) {
  val usedBytes: Long
    get() = (capacityBytes - availableBytes).coerceAtLeast(0)

  /** What is in use, 0 to 100. */
  val percent: Double
    get() = usedBytes * 100.0 / capacityBytes

  /** What is used of the inodes, 0 to 100; null where the filesystem counts none. */
  val inodePercent: Double?
    get() = if (inodes != null && inodesFree != null && inodes > 0) (inodes - inodesFree) * 100.0 / inodes else null

  /** The percent in use from which it is about to run out. */
  val warnsAt: Double
    get() = evictsAt - AHEAD

  val nearlyFull: Boolean
    get() = percent >= warnsAt || (inodePercent ?: 0.0) >= INODES

  /** How far it is past the mark it ends at, by its bytes or its inodes; below 0 before it. */
  val past: Double
    get() = maxOf(percent - evictsAt, (inodePercent ?: 0.0) - INODES)

  /** Whether at [now] it is to be told: at once past its mark, else once it stays close to it, as the kubelet removes unused images on the way there. */
  fun tellsAt(now: Instant): Boolean = past >= 0 || fullSince != null && Duration.between(fullSince, now) >= HOLDS

  companion object {
    /** `imagefs.available<15%` of the kubelet, which it also measures on the one disk of a machine. */
    const val WITH_IMAGES = 85.0

    /** `nodefs.available<10%`, all that counts on a disk without the images. */
    const val WITHOUT_IMAGES = 90.0

    private const val AHEAD = 5.0

    /** The percent of the inodes from which they are about to run out: the kubelet puts pods out from 95. */
    private const val INODES = 90.0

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
    get() = listOfNotNull(main, images).maxWith(compareBy<NodeDisk> { it.nearlyFull }.thenBy { it.past })

  /** Under pressure with room again: the kubelet keeps the condition a while (5 min unless told otherwise) after the last read that found it short. */
  val spaceIsBack: Boolean
    get() = pressed && listOfNotNull(main, images).none { it.nearlyFull }

  /** What Now and the row of the machine tell at [now]: the disk closest to its end once it is to be told, and under pressure whatever it holds. */
  fun toldAt(now: Instant): DiskFill? {
    if (!pressed && listOfNotNull(main, images).none { it.tellsAt(now) }) return null
    val disk = fullest
    return DiskFill(disk.percent.toInt(), disk.availableBytes, disk.inodePercent?.toInt(), ofImages = disk === images, back = spaceIsBack, nearlyFull = disk.nearlyFull)
  }

  companion object {
    /** The condition of a Node by which its kubelet reports that a disk runs out. */
    const val PRESSURE = "DiskPressure"

    /** What the kubelet says in [summary] of its disks; null when it does not measure them. */
    fun of(summary: StatsSummary): NodeDisks? {
      val fs = summary.node.fs
      val main = disk(fs) ?: return null
      // The images on the main disk are told as that same filesystem.
      val images = summary.node.runtime?.imageFs?.takeUnless { sameDisk(it, fs) }?.let(::disk)
      return NodeDisks(if (images == null) main else main.copy(evictsAt = NodeDisk.WITHOUT_IMAGES), images)
    }

    /**
     * Whether [a] and [b] are measures of one filesystem, which the kubelet does not name. It
     * takes them a moment apart, so what is free may have moved a little, and with it the count of
     * the inodes on XFS. Two disks of one size as full as each other pass for one.
     */
    fun sameDisk(a: NodeFs?, b: NodeFs?): Boolean {
      fun close(x: Long?, y: Long?, of: Long?) = x == null || y == null || abs(x - y) <= (of ?: 0) / 100
      return a != null && b != null && a.capacityBytes == b.capacityBytes && close(a.availableBytes, b.availableBytes, a.capacityBytes) && close(a.inodes, b.inodes, a.inodes)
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

/**
 * How full a disk of a machine is as Now tells it, [ofImages] when it is the one of the images
 * alone, [back] when a pressure is about to end ([NodeDisks.spaceIsBack]), [nearlyFull] as the
 * disk is ([NodeDisk.nearlyFull]).
 */
@Serializable
data class DiskFill(val percent: Int, val leftBytes: Long, val inodePercent: Int? = null, val ofImages: Boolean = false, val back: Boolean = false, val nearlyFull: Boolean = true)
