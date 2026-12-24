package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** What the quotas of a namespace leave, with who fills them read from the cluster. */
object QuotaReads {
  /** What is used of each resource the [quotas] of [namespace] cap, and which workloads of its [pods], null when they could not be read, take the most of it. */
  @Suppress("UNUSED_PARAMETER")
  suspend fun uses(client: KubeClient, namespace: String, quotas: List<JsonObject>, pods: List<KubePod>?): List<QuotaUse> = Namespaces.quotas(quotas, pods.orEmpty())
}
