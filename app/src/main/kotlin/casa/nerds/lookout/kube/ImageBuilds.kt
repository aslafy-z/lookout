package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/**
 * The builds the pods of a workload run under one image reference. A tag that was pushed again
 * between two pulls (`latest`) gives its pods different programs, though their spec is the same.
 */
object ImageBuilds {
  private const val ARCH = "kubernetes.io/arch"

  /** The characters of a digest that tell it from another. */
  private const val SHOWN = 12

  /**
   * The containers [entries] of a workload, with the builds of each whose [pods] run several, the
   * most run first. Pods that still have another reference are of another revision and left out.
   * Two machines of [nodes] with different processors may tell different digests of one build: only
   * the pods of one processor are compared, those of the one with the most builds are told, and a
   * machine whose processor is not known is compared with itself alone.
   */
  fun told(entries: List<Entry>, pods: List<KubePod>, nodes: List<KubeNode>): List<Entry> {
    val arch = nodes.associate { it.metadata.name to it.metadata.labels[ARCH] }
    val current = pods.filter { it.metadata.deletionTimestamp == null }
    return entries.map { entry ->
      val runs = current.mapNotNull { pod -> digest(pod, entry)?.let { it to (arch[pod.spec.nodeName] ?: pod.spec.nodeName) } }
      val alike = runs.groupBy({ it.second }, { it.first }).values.maxByOrNull { it.distinct().size }.orEmpty()
      val builds = alike.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
      if (builds.size < 2) return@map entry
      val lines = listOf(txt(R.string.builds_of_tag, builds.size)) + builds.map { (digest, count) -> listOf(raw(digest.substringAfter(':').take(SHOWN)), plural(R.plurals.fleet_pods, count, count)).joined(" · ") }
      entry.copy(facts = entry.facts + (txt(R.string.label_builds) to lines.joined("\n")))
    }
  }

  /** The digest [pod] runs the container [entry] at; null when its spec names another image, or before the kubelet tells. */
  private fun digest(pod: KubePod, entry: Entry): String? {
    if ((pod.spec.containers + pod.spec.initContainers).none { it.name == entry.title && it.image == entry.image }) return null
    val id = (pod.status.containerStatuses + pod.status.initContainerStatuses).firstOrNull { it.name == entry.title }?.imageID
    return id?.substringAfterLast('@', "")?.ifEmpty { null }
  }
}
