package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The page of a Lease: who holds it, and whether it is still renewed. */
object Leases {
  const val GROUP = "coordination.k8s.io"
  const val KIND = "Lease"

  /** Where each kubelet renews the lease of its node: a node holds those, no pod does. */
  private const val NODES = "kube-node-lease"

  /** What a lease may be late by before it is told as not renewed: the clock of the device and that of its holder differ. */
  private val GRACE: Duration = Duration.ofMinutes(1)

  /** The id a client puts after the name of its host, to tell two of its runs apart. */
  private val RUN = Regex("_[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$")

  private val POD_NAME = Regex("[a-z0-9]([-.a-z0-9]*[a-z0-9])?")

  /** Who holds [obj], without the id a client puts after its host name; null when nobody does, or for an object that is no Lease. */
  fun holder(obj: JsonObject): String? = obj.text("spec", "holderIdentity")?.replace(RUN, "")?.ifEmpty { null }

  /**
   * A lease past its time is one its holder lost: another may take it. One that says neither when it was renewed nor for how long is not judged.
   * [stopped] is the part of the control plane that renewed it, when it does not run any more.
   */
  fun page(obj: JsonObject, now: Instant, stopped: AttentionItem.NoControl? = null): KindPage {
    val holder = holder(obj)
    val renewed = time(obj, "renewTime")
    val lasts = duration(obj)
    val late = expired(obj, now)
    val hands = obj.text("spec", "leaseTransitions")?.toIntOrNull() ?: 0
    val problem =
      stopped?.let { ControlPlane.said(it, now) } ?: if (holder != null && renewed != null && late) txt(R.string.lease_late_since, ObjectFacts.age(Duration.between(renewed, now))) else null
    return KindPage(
      rows =
        listOfNotNull(
          holder?.let { row(R.string.label_lease_holder, it) },
          time(obj, "acquireTime")?.takeIf { holder != null }?.let { row(R.string.label_lease_since, ObjectFacts.ago(it, now)) },
          // The problem says for how long it was not.
          renewed?.takeIf { problem == null }?.let { row(R.string.label_lease_renewed, ObjectFacts.ago(it, now)) },
          lasts?.let { row(R.string.label_lease_lasts, txt(R.string.lease_lasts, ObjectFacts.age(it))) },
          hands.takeIf { it > 0 }?.let { row(R.string.label_lease_hands, plural(R.plurals.lease_hands, it, it)) },
        ),
      headline = txt(if (holder == null) R.string.lease_nobody else if (late) R.string.lease_late else R.string.lease_held),
      problem = problem,
      health = if (stopped != null) PageHealth.FAIL else if (late) PageHealth.WARN else null,
    )
  }

  /** Whether the holder of [obj] let its time pass without a renewal. */
  private fun expired(obj: JsonObject, now: Instant): Boolean {
    val renewed = time(obj, "renewTime") ?: return false
    return now.isAfter(renewed + (duration(obj) ?: return false) + GRACE)
  }

  private fun duration(obj: JsonObject): Duration? = obj.text("spec", "leaseDurationSeconds")?.toLongOrNull()?.let(Duration::ofSeconds)

  /**
   * The one of [pods], by name, that does the work the others stand by for: it alone holds one of the
   * [leases] of their namespace. Some clients put words of their own after the name of the pod. Null for a
   * single pod, and when several hold one: they share the work.
   */
  fun leader(leases: List<JsonObject>, pods: List<String>, now: Instant): String? {
    if (pods.size < 2) return null
    val holders = leases.filterNot { expired(it, now) }.mapNotNull(::holder)
    return pods.filter { pod -> holders.any { it == pod || it.startsWith("$pod-") || it.startsWith("${pod}_") } }.singleOrNull()
  }

  /**
   * [page] with a link to the pod that holds [obj], when one of its namespace does: it goes by
   * the name of its host, which for a static pod is that of the node its own name ends with.
   * The late lease of the scheduler or of the controllers says what it means for the cluster, when they did nothing since.
   */
  suspend fun read(client: KubeClient, obj: JsonObject, now: Instant): KindPage {
    val page = page(obj, now, if (expired(obj, now)) stopped(client, obj, now) else null)
    val namespace = obj.text("metadata", "namespace")?.takeIf { it != NODES } ?: return page
    val holder = holder(obj)?.takeIf(POD_NAME::matches) ?: return page
    val pod = listOf(holder, "${obj.text("metadata", "name")}-$holder").firstOrNull { exists(client, namespace, it) } ?: return page
    return page.copy(links = listOf(txt(R.string.link_pod) to Ref("Pod", namespace, pod)))
  }

  /** What Now tells of the part of the control plane that renews [obj]; null when it runs, or when that cannot be read. */
  private suspend fun stopped(client: KubeClient, obj: JsonObject, now: Instant): AttentionItem.NoControl? {
    val part = obj.text("metadata", "name")
    if (obj.text("metadata", "namespace") != ControlPlane.NAMESPACE || part != ControlPlane.SCHEDULER && part != ControlPlane.CONTROLLERS) return null
    return try {
      ControlPlane.read(client, now).firstOrNull { it.part == part }
    } catch (_: IOException) {
      null
    }
  }

  private suspend fun exists(client: KubeClient, namespace: String, pod: String): Boolean =
    try {
      client.getPod(namespace, pod)
      true
    } catch (_: IOException) {
      false
    }

  private fun time(obj: JsonObject, field: String): Instant? = obj.text("spec", field)?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
