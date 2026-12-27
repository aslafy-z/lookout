package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.DiskFill
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** What Now says of a machine short of memory, disk or process ids, or that reports another problem of its own, line by line. */
internal object PressureWords {

  /** What its kubelet reports, with the other problems it does; how full its disk is, how many pods wait for the pressure to end, then what the first problem says. */
  fun lines(item: AttentionItem.NodePressure): Txt {
    val under = item.conditions.takeIf { it.isNotEmpty() }?.let { txt(R.string.now_node_pressure, it.joinToString()) }
    val state = if (under == null || item.problems.isEmpty()) under else txt(R.string.now_node_pressure_reports, under, item.problems.joinToString())
    val others = if (under == null) reports(item.problems) else null
    val waiting = item.waiting.takeIf { it > 0 }?.let { plural(R.plurals.now_node_waiting, it, it) }
    return listOfNotNull(state, item.disk?.let(::fill), if (under != null && item.disk?.back == true) txt(R.string.now_node_space_back) else null, waiting, others, item.said?.let(::raw)).joined("\n")
  }

  /** What a machine reports against itself, by the names of its conditions; null for nothing. */
  fun reports(problems: List<String>): Txt? = problems.takeIf { it.isNotEmpty() }?.let { txt(R.string.now_node_reports, it.joinToString()) }

  /** How full the disk is and what is left of it, on one line. */
  fun fill(disk: DiskFill): Txt {
    val full = txt(if (disk.ofImages) R.string.now_node_image_disk else R.string.now_node_disk, disk.percent, ContainerResources.showUse(ContainerResources.DISK, disk.leftBytes.toDouble()))
    // The inodes are told once they are what runs out.
    val inodes = disk.inodePercent?.takeIf { it > disk.percent && it >= INODES }?.let { txt(R.string.now_volume_inodes, it) }
    return listOfNotNull(full, inodes).joined(" \u00b7 ")
  }

  private const val INODES = 85
}
