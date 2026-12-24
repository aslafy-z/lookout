package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * A machine a volume is attached to: [node], not ready since [lost] when it is, and the [pods] there
 * that mount the volume. [alone] is a volume one machine at a time may write to: another one waits for it.
 */
data class VolumeHold(val node: String, val lost: Instant? = null, val pods: List<Ref> = emptyList(), val alone: Boolean = true) {
  /** Where the volume is, and for how long that machine has not been ready. */
  fun said(now: Instant): Txt =
    if (lost == null) txt(R.string.volume_attached_to, node) else txt(R.string.volume_attached_lost, node, ObjectFacts.age(Duration.between(lost, now)))

  /** The machine, then the pods that keep the volume there. */
  val links: List<Pair<Txt, Ref>>
    get() = listOf(txt(R.string.link_attached_to) to Ref("Node", null, node)) + pods.map { txt(R.string.link_mounted_by) to it }

  /** What frees the volume of a machine that is lost; null while that machine is ready, as its pods let it go. */
  val way: Txt?
    get() = if (lost == null || !alone || pods.isEmpty()) null else txt(R.string.volume_attached_way, pods.joinToString { it.name }, node)
}

/** Who holds a volume that a pod elsewhere waits for: the event that says it does not attach names neither the machine nor the pod. */
object VolumeHolds {
  /** The volume [pod] waits for, as the last of [events], those about it, that says one does not attach names it. */
  fun waited(pod: KubePod, events: Collection<KubeEvent>): String? {
    if (pod.starting == null) return null
    val scheduled = pod.status.conditions.firstOrNull { it.type == "PodScheduled" && it.status == "True" }?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val last = events.filter { it.reason == "FailedAttachVolume" && (scheduled == null || it.lastSeen?.isBefore(scheduled) != true) }.maxByOrNull { it.lastSeen ?: Instant.MIN }
    return last?.let { VOLUME.find(it.said)?.groupValues?.get(1) }
  }

  /**
   * The machines [volume] is attached to, read now. For a pod on [mine], none when the volume is there
   * already or may be on several machines at once: another machine is then not what it waits for.
   */
  suspend fun read(kube: KubeClient, volume: String, mine: String?): List<VolumeHold> = coroutineScope {
    val attached = known { kube.raw(ATTACHMENTS) }.list("items").filter { it.text("spec", "source", "persistentVolumeName") == volume && it.text("status", "attached") == "true" }
    val nodes = attached.mapNotNull { it.text("spec", "nodeName") }.distinct().sorted()
    if (nodes.isEmpty() || (mine != null && mine in nodes)) return@coroutineScope emptyList()
    val spec = known { kube.raw("/api/v1/persistentvolumes/${ApiPath.segment(volume)}") }.at("spec")
    val alone = spec.list("accessModes").none { it.text().orEmpty() in SHARED }
    if (mine != null && !alone) return@coroutineScope emptyList()
    val claim = spec.text("claimRef", "name")
    val namespace = spec.text("claimRef", "namespace")
    val pods = async { if (claim == null || namespace == null) emptyList() else known { kube.listPods(namespace).items }.orEmpty() }
    nodes
      .map { node ->
        async {
          val read = known { kube.get("/api/v1/nodes/${ApiPath.segment(node)}", KubeNode.serializer()) }
          val there = pods.await().filter { p -> p.spec.nodeName == node && p.status.phase.orEmpty() !in OVER && p.spec.volumes.any { it.persistentVolumeClaim?.claimName == claim } }
          VolumeHold(node, read?.let(::lostSince), there.map { Ref("Pod", namespace, it.metadata.name) }, alone)
        }
      }
      .awaitAll()
  }

  private fun lostSince(node: KubeNode): Instant? =
    if (node.isReady) null else node.status.conditions.firstOrNull { it.type == "Ready" }?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** What [read] answers, null when it fails: what is not known is left out of what is told. */
  private suspend fun <T> known(read: suspend () -> T): T? =
    try {
      read()
    } catch (_: IOException) {
      null
    }

  private val ATTACHMENTS = KubeClient.collection("/apis/storage.k8s.io/v1", "volumeattachments", null)

  /** How Kubernetes names the volume in what it says of one that does not attach. */
  private val VOLUME = Regex("volume \"([^\"]+)\"")

  /** The access modes of a volume that several machines may have at once. */
  private val SHARED = setOf("ReadWriteMany", "ReadOnlyMany")

  /** The phases of a pod that let its volumes go. */
  private val OVER = setOf("Succeeded", "Failed")
}
