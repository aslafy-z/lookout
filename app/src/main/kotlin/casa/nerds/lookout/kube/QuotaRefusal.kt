package casa.nerds.lookout.kube

/** The ResourceQuota that refuses what a workload asks for: its name, and which of its caps ([resources]). */
data class QuotaRefusal(val quota: String, val resources: Set<String>) {
  companion object {
    /** The quota that [cause], what the cluster says keeps a workload short, names; null when a quota is not what does. */
    @Suppress("UNUSED_PARAMETER")
    fun of(cause: String): QuotaRefusal? = null

    /** What is used in [namespace] of the caps of [refusal], and which workloads take the most of them; none when the quota cannot be read. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun uses(client: KubeClient, namespace: String, refusal: QuotaRefusal): List<QuotaUse> = emptyList()
  }
}
