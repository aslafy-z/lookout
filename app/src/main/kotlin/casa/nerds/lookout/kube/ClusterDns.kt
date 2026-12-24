package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The DNS the pods of a cluster ask: the Service `kube-dns` of `kube-system`, whatever runs behind it. */
object ClusterDns {
  const val NAMESPACE = "kube-system"
  const val SERVICE = "kube-dns"

  /** A DNS with nothing behind it for less than this may be restarting. */
  val DOWN_GRACE: Duration = Duration.ofMinutes(2)

  /** The item of a DNS that has nothing to answer behind it at [now], from the [slices] of its Service. */
  @Suppress("UNUSED_PARAMETER") fun down(slices: List<JsonObject>, now: Instant): AttentionItem.NoDns? = null

  /** What [down] tells of the cluster of [kube]. */
  @Suppress("UNUSED_PARAMETER") suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.NoDns> = emptyList()
}
