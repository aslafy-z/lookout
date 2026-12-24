package casa.nerds.lookout.kube

import java.io.IOException
import kotlinx.serialization.json.JsonObject

/** What the quotas of a namespace leave, with who fills them read from the cluster. */
object QuotaReads {
  /**
   * What is used of each resource the [quotas] of [namespace] cap, and which workloads of its
   * [pods], null when they could not be read, or which of its claims take the most of it. The
   * claims are read only when a quota caps them.
   */
  suspend fun uses(client: KubeClient, namespace: String, quotas: List<JsonObject>, pods: List<KubePod>?): List<QuotaUse> {
    val capped = quotas.any { q -> Namespaces.caps(q).any { (resource) -> QuotaShares.ofClaims(resource) } }
    return Namespaces.quotas(quotas, pods, if (capped) claims(client, namespace) else emptyList())
  }

  /** The claims of [namespace]; none when they cannot be read, as they only add to what the quota tells. */
  private suspend fun claims(client: KubeClient, namespace: String): List<JsonObject> =
    try {
      client.raw("/api/v1/namespaces/$namespace/persistentvolumeclaims").list("items").mapNotNull { it as? JsonObject }
    } catch (_: IOException) {
      emptyList()
    }
}
