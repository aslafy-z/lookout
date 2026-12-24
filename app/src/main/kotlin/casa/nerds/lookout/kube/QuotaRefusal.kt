package casa.nerds.lookout.kube

import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** The ResourceQuota that refuses what a workload asks for: its name, and which of its caps ([resources]). */
data class QuotaRefusal(val quota: String, val resources: Set<String>) {
  companion object {
    /** The words of the API server, which lists only the caps that would be passed. */
    private val SAID = Regex("""exceeded quota: ([^\s,]+), requested: (\S+), used: """)

    /** The quota that [cause], what the cluster says keeps a workload short, names; null when a quota is not what does. */
    fun of(cause: String): QuotaRefusal? = SAID.find(cause)?.destructured?.let { (quota, asked) -> QuotaRefusal(quota, asked.split(',').mapTo(LinkedHashSet()) { it.substringBefore('=') }) }

    /** What is used in [namespace] of the caps of [refusal], and which workloads or claims take the most of them; none when the quota cannot be read. */
    suspend fun uses(client: KubeClient, namespace: String, refusal: QuotaRefusal): List<QuotaUse> = coroutineScope {
      val pods = async { orNull { client.listPods(namespace).items } }
      val quota = orNull { client.raw("/api/v1/namespaces/$namespace/resourcequotas/${refusal.quota}") }
      if (quota == null) {
        pods.cancel()
        emptyList()
      } else {
        QuotaReads.uses(client, namespace, listOf(quota), pods.await()).filter { it.resource in refusal.resources }
      }
    }

    /** The answer of [read], which only adds to what the page tells; null when there is none. */
    private suspend fun <T> orNull(read: suspend () -> T): T? =
      try {
        read()
      } catch (_: IOException) {
        null
      }
  }
}
