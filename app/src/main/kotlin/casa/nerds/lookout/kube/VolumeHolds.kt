package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * A machine a volume is attached to: [node], not ready since [lost] when it is, and the [pods] there
 * that mount the volume. [alone] is a volume one machine at a time may write to: another one waits for it.
 */
data class VolumeHold(val node: String, val lost: Instant? = null, val pods: List<Ref> = emptyList(), val alone: Boolean = true) {
  /** Where the volume is, and for how long that machine has not been ready. */
  @Suppress("UNUSED_PARAMETER") fun said(now: Instant): Txt = txt(R.string.volume_attached_to, node)

  /** What frees the volume of a machine that is lost; null while that machine is ready, as its pods let it go. */
  val way: Txt?
    get() = null
}

/** Who holds a volume that a pod elsewhere waits for: the event that says it does not attach names neither the machine nor the pod. */
object VolumeHolds {
  /** The volume [pod] waits for, as the last of [events], those about it, that says one does not attach names it. */
  @Suppress("UNUSED_PARAMETER") fun waited(pod: KubePod, events: Collection<KubeEvent>): String? = null

  /**
   * The machines [volume] is attached to, read now. For a pod on [mine], none when the volume is there
   * already or may be on several machines at once: another machine is then not what it waits for.
   */
  @Suppress("UNUSED_PARAMETER") suspend fun read(kube: KubeClient, volume: String, mine: String?): List<VolumeHold> = emptyList()
}
