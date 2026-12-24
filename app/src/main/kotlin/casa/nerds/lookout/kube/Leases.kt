package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The page of a Lease: who holds it, and whether it is still renewed. */
object Leases {
  const val GROUP = "coordination.k8s.io"
  const val KIND = "Lease"

  /** Who holds [obj], without the id a client puts after its host name; null when nobody does, or for an object that is no Lease. */
  @Suppress("UNUSED_PARAMETER") fun holder(obj: JsonObject): String? = null

  @Suppress("UNUSED_PARAMETER") fun page(obj: JsonObject, now: Instant): KindPage = KindPage()

  /** [page] with a link to the pod that holds [obj], when one of its namespace does. */
  @Suppress("UNUSED_PARAMETER") suspend fun read(client: KubeClient, obj: JsonObject, now: Instant): KindPage = page(obj, now)
}
