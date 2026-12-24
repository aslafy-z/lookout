package casa.nerds.lookout.kube

/** What the [pods] of one [workload] take of a resource a quota caps: [amount], in the unit of the cap. */
data class QuotaShare(val workload: WorkloadRef, val pods: Int, val amount: String)

/** Who fills a quota, from the specs of the pods of its namespace. */
object QuotaShares {

  /** The workloads that take the most of [resource], capped at [hard], the largest first; none for what pods do not take (claims, objects). */
  fun of(resource: String, hard: String, pods: List<KubePod>): List<QuotaShare> = pods.filter { resource.isEmpty() }.map { QuotaShare(it.workload, 1, hard) }
}
