package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * The scheduler and the controllers of a cluster. When one of them stops, what runs goes on and
 * looks well, and nothing new happens: only its lease, which it renews every few seconds, tells.
 */
object ControlPlane {
  const val NAMESPACE = "kube-system"
  const val SCHEDULER = "kube-scheduler"
  const val CONTROLLERS = "kube-controller-manager"

  /** Another machine takes a lease of 15 s well before this, where there is one to take it. */
  private val GRACE: Duration = Duration.ofMinutes(2)

  /** What the clock of the device may be ahead by, where no API server renews a lease to tell the time of the cluster. */
  private val DEVICE_AHEAD: Duration = Duration.ofMinutes(8)

  /** The lease each API server renews to say that it runs (Kubernetes 1.26). */
  private const val API_SERVER = "apiserver.kubernetes.io/identity"

  /** The owners whose pods the controllers make, by the kind the pod names. */
  private val MAKERS = setOf("ReplicaSet", "StatefulSet", "DaemonSet", "Job")

  /**
   * The parts whose lease, among the [leases] of `kube-system`, nobody renews any more. Late by
   * the time of the API servers' own leases, which also stand still when the cluster can write
   * nothing: that is another trouble.
   */
  fun late(leases: List<JsonObject>, now: Instant): List<AttentionItem.NoControl> {
    val clock = leases.filter { it.text("metadata", "labels", API_SERVER) != null }.mapNotNull(::renewed).maxOrNull() ?: now.minus(DEVICE_AHEAD)
    return listOf(CONTROLLERS, SCHEDULER).mapNotNull { part ->
      val since = leases.firstOrNull { it.text("metadata", "name") == part }?.let(::renewed)
      since?.takeIf { Duration.between(it, clock) > GRACE }?.let { AttentionItem.NoControl(part, it.toString()) }
    }
  }

  /**
   * Whether the part whose lease was last renewed at [since] did its work later, by the [pods] it
   * makes or places: a lease stays behind when a part is told to ask for none (`--leader-elect=false`).
   */
  fun worked(part: String, since: Instant, pods: List<PodSummary>): Boolean =
    pods.any { pod ->
      val made = pod.meta.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }
      val maker = pod.meta.ownerReferences.firstOrNull { it.controller == true }?.kind
      made != null && made.isAfter(since.plus(GRACE)) && if (part == SCHEDULER) pod.node != null && maker != null && maker != "Node" else maker in MAKERS
    }

  /** What [late] tells of the cluster of [kube], the pods read only when it tells something; nothing where the credentials may not read them, or the cluster has no such lease. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.NoControl> =
    try {
      val late = late(kube.raw(KubeClient.collection("/apis/${Leases.GROUP}/v1", "leases", NAMESPACE)).list("items").mapNotNull { it as? JsonObject }, now)
      val pods = if (late.isEmpty()) emptyList() else kube.podLines()
      late.filterNot { worked(it.part, Instant.parse(it.since), pods) }
    } catch (e: KubeApiException) {
      if (e.code == 403 || e.code == 404) emptyList() else throw e
    }

  /** What it means that the part of [item] does not run, and for how long it has not. */
  fun said(item: AttentionItem.NoControl, now: Instant): Txt =
    txt(if (item.part == SCHEDULER) R.string.now_scheduler_down else R.string.now_controllers_down, ObjectFacts.age(Duration.between(Instant.parse(item.since), now)))

  private fun renewed(lease: JsonObject): Instant? = lease.text("spec", "renewTime")?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
