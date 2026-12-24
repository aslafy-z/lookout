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

  /** A lease past its time is one its holder lost: another may take it. One that says neither when it was renewed nor for how long is not judged. */
  fun page(obj: JsonObject, now: Instant): KindPage {
    val holder = holder(obj)
    val renewed = time(obj, "renewTime")
    val lasts = obj.text("spec", "leaseDurationSeconds")?.toLongOrNull()?.let(Duration::ofSeconds)
    val late = renewed != null && lasts != null && now.isAfter(renewed + lasts + GRACE)
    val hands = obj.text("spec", "leaseTransitions")?.toIntOrNull() ?: 0
    return KindPage(
      rows =
        listOfNotNull(
          holder?.let { row(R.string.label_lease_holder, it) },
          time(obj, "acquireTime")?.takeIf { holder != null }?.let { row(R.string.label_lease_since, ObjectFacts.ago(it, now)) },
          renewed?.let { row(R.string.label_lease_renewed, ObjectFacts.ago(it, now)) },
          lasts?.let { row(R.string.label_lease_lasts, txt(R.string.lease_lasts, ObjectFacts.age(it))) },
          hands.takeIf { it > 0 }?.let { row(R.string.label_lease_hands, plural(R.plurals.lease_hands, it, it)) },
        ),
      headline = txt(if (holder == null) R.string.lease_nobody else if (late) R.string.lease_late else R.string.lease_held),
      problem = if (holder != null && late) txt(R.string.lease_late_since, ObjectFacts.age(Duration.between(renewed, now))) else null,
      health = if (late) PageHealth.WARN else null,
    )
  }

  /**
   * [page] with a link to the pod that holds [obj], when one of its namespace does: it goes by
   * the name of its host, which for a static pod is that of the node its own name ends with.
   */
  suspend fun read(client: KubeClient, obj: JsonObject, now: Instant): KindPage {
    val page = page(obj, now)
    val namespace = obj.text("metadata", "namespace")?.takeIf { it != NODES } ?: return page
    val holder = holder(obj)?.takeIf(POD_NAME::matches) ?: return page
    val pod = listOf(holder, "${obj.text("metadata", "name")}-$holder").firstOrNull { exists(client, namespace, it) } ?: return page
    return page.copy(links = listOf(txt(R.string.link_pod) to Ref("Pod", namespace, pod)))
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
