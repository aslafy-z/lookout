package casa.nerds.lookout.kube

/**
 * What fills the main disk of a machine, of [capacityBytes], as its kubelet measures it: the
 * [images], null where they have a disk of their own, what the [pods] wrote there outside of
 * their volumes, and the [rest], which it does not split: logs, the files of the system, and the volumes
 * kept on that disk, among them those of [claims] (`namespace/name`).
 */
data class DiskParts(val capacityBytes: Long, val images: Long?, val pods: Long, val rest: Long, val claims: List<String>) {

  /** What [bytes] takes of the disk, 0 to 1. */
  fun share(bytes: Long): Float = bytes.toFloat() / capacityBytes

  companion object {
    /** The parts in [summary]; null when the kubelet does not measure its disk. */
    fun of(summary: StatsSummary): DiskParts? {
      val fs = summary.node.fs ?: return null
      val capacity = fs.capacityBytes?.takeIf { it > 0 } ?: return null
      // What root keeps for itself is no part: it holds nothing.
      val used = fs.usedBytes ?: return null
      val stored = summary.node.runtime?.imageFs?.takeIf { NodeDisks.sameDisk(it, fs) }
      // What the containers wrote in their own layers is kept with the images: containerd counts it there, the kubelet with their pods.
      val layers = summary.pods.sumOf { pod -> pod.containers.sumOf { it.rootfs?.usedBytes ?: 0 } }
      val images = stored?.usedBytes?.let { (it - layers).coerceAtLeast(0) }
      val pods = summary.pods.sumOf { it.ephemeral?.usedBytes ?: 0 }.let { if (stored == null) (it - layers).coerceAtLeast(0) else it }
      // The volume of a claim that is a directory of the disk reports the size of the disk.
      val claims = summary.pods.flatMap { it.volume }.filter { it.capacityBytes == capacity }.mapNotNull { v -> v.pvcRef?.let { "${it.namespace}/${it.name}" } }
      return DiskParts(capacity, images, pods, (used - (images ?: 0) - pods).coerceAtLeast(0), claims.distinct().sorted())
    }
  }
}
