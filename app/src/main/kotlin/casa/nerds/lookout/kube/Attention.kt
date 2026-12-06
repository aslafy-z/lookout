package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Something on the cluster that needs a person, most urgent first. */
@Serializable
sealed interface AttentionItem {
  val severity: Severity

  /** Pods of one workload whose containers fail to start or keep crashing. */
  @Serializable
  data class FailingWorkload(val workload: WorkloadRef, val reason: String, val restarts: Int, val pods: List<KubePod>) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /** A CronJob with runs (its Jobs) whose pods failed, and when the last of them did. */
  @Serializable
  data class FailingCronJob(val namespace: String, val name: String, val failedRuns: Int, val reason: String, val lastFailure: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /** Pods of one workload that the scheduler cannot place. */
  @Serializable
  data class Unschedulable(val workload: WorkloadRef, val message: String?, val pods: List<KubePod>) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  @Serializable
  data class NodeNotReady(val node: KubeNode) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A node whose kubelet reports it short of memory, disk or process ids: [conditions] are the ones that are true. */
  @Serializable
  data class NodePressure(val node: String, val conditions: List<String>) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A node closed to new pods [since] longer than [Attention.CORDON_GRACE]: maintenance that may have been forgotten. */
  @Serializable
  data class NodeCordoned(val node: String, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** Pods of one workload asked to go that are still there; [since] is when the first of them should have been gone. */
  @Serializable
  data class StuckDeletion(val workload: WorkloadRef, val pods: List<String>, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** An Argo CD application that is degraded, missing or out of sync. */
  @Serializable
  data class GitOpsApp(val name: String, val namespace: String, val sync: String, val health: String) : AttentionItem {
    override val severity: Severity
      get() = if (health == "Degraded" || health == "Missing") Severity.FAIL else Severity.WARN
  }

  /** A Ceph cluster that does not report HEALTH_OK, with its first check. */
  @Serializable
  data class Storage(val health: String, val message: String?) : AttentionItem {
    override val severity: Severity
      get() = if (health == "HEALTH_ERR") Severity.FAIL else Severity.WARN
  }

  /** A cert-manager Certificate that is not Ready, expired, or close to its end and not renewed. */
  @Serializable
  data class Certificate(val namespace: String, val name: String, val message: String, val failing: Boolean) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /** A CloudNativePG cluster without a primary, or with instances that are not ready. */
  @Serializable
  data class Database(val namespace: String, val name: String, val message: String, val failing: Boolean) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }
}

enum class Severity {
  FAIL,
  WARN,
}

object Attention {

  /** Pods pending for less than this are still normal start-up, not a problem. */
  val PENDING_GRACE: Duration = Duration.ofMinutes(2)

  /** A node cordoned for less than this is maintenance under way. */
  val CORDON_GRACE: Duration = Duration.ofHours(1)

  /** A pod gone within this of the end of its grace period is a slow stop, not a stuck one. */
  val DELETION_GRACE: Duration = Duration.ofMinutes(10)

  /**
   * [cronJobs] names the CronJob of each Job it started, by the Job's namespace and name: the
   * failing pods of those Jobs count as failed runs of their CronJob.
   */
  fun items(pods: List<KubePod>, nodes: List<KubeNode>, now: Instant, cronJobs: Map<Pair<String, String>, String> = emptyMap()): List<AttentionItem> {
    fun cronJobOf(w: WorkloadRef) = if (w.kind == "Job") cronJobs[w.namespace to w.name] else null
    val (runs, others) = pods.filter { it.problem != null }.groupBy { it.workload }.entries.partition { cronJobOf(it.key) != null }
    val failing =
      others
        .map { (workload, group) ->
          AttentionItem.FailingWorkload(workload, group.first().problem!!, group.sumOf { it.restarts }, group.sortedByDescending { it.restarts })
        }
        .sortedByDescending { it.restarts }
    val failingCronJobs =
      runs
        .groupBy { (job, _) -> job.namespace to cronJobOf(job)!! }
        .map { (cronJob, jobs) ->
          val last = jobs.flatMap { it.value }.maxBy { failedAt(it) ?: Instant.MIN }
          AttentionItem.FailingCronJob(cronJob.first, cronJob.second, jobs.size, last.problem!!, failedAt(last)?.toString())
        }
        .sortedWith(compareBy({ it.namespace }, { it.name }))
    val unschedulable =
      pods
        .filter { it.isUnschedulable && (it.startedAt?.let { s -> Duration.between(s, now) > PENDING_GRACE } ?: true) }
        .groupBy { it.workload }
        .map { (workload, group) -> AttentionItem.Unschedulable(workload, group.first().unschedulableMessage, group) }
        .sortedBy { it.workload.name }
    val notReady = nodes.filterNot { it.isReady }.sortedBy { it.metadata.name }.map { AttentionItem.NodeNotReady(it) }
    val pressure = nodes.filter { it.pressures.isNotEmpty() }.sortedBy { it.metadata.name }.map { AttentionItem.NodePressure(it.metadata.name, it.pressures.sorted()) }
    // A long cordon is a reminder: a node already listed for something worse is not listed twice.
    val cordoned =
      nodes
        .filter { it.isReady && it.pressures.isEmpty() }
        .mapNotNull { n -> n.cordonedSince?.takeIf { Duration.between(it, now) > CORDON_GRACE }?.let { AttentionItem.NodeCordoned(n.metadata.name, it.toString()) } }
        .sortedBy { it.node }
    return failing + failingCronJobs + notReady + pressure + unschedulable + stuckDeletions(pods, now) + cordoned
  }

  /** The pods still there [DELETION_GRACE] after the end of their grace period, by workload, the longest stuck first. */
  private fun stuckDeletions(pods: List<KubePod>, now: Instant): List<AttentionItem> {
    val limit = now.minus(DELETION_GRACE)
    return pods
      .mapNotNull { p -> p.metadata.deletionTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }?.takeIf { it < limit }?.let { p to it } }
      .groupBy { it.first.workload }
      .map { (workload, stuck) -> AttentionItem.StuckDeletion(workload, stuck.sortedBy { it.second }.map { it.first.metadata.name }, stuck.minOf { it.second }.toString()) }
      .sortedBy { it.since }
  }

  /** When a failing pod last stopped, or when it started where the pod does not say. */
  private fun failedAt(pod: KubePod): Instant? =
    pod.status.containerStatuses.mapNotNull { c -> c.state.terminated?.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } }.maxOrNull() ?: pod.startedAt

  /** The cert-manager Certificates of a list answer (its `items`) that need a person, failing first. */
  fun certificates(items: List<JsonObject>, now: Instant): List<AttentionItem> =
    troubled(items) { IntegrationPages.certificateTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.Certificate(namespace, name, t.message, t.failing) }

  /** The CloudNativePG Clusters of a list answer (its `items`) that need a person, failing first. */
  fun databases(items: List<JsonObject>, now: Instant): List<AttentionItem> =
    troubled(items) { IntegrationPages.databaseTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.Database(namespace, name, t.message, t.failing) }

  private fun troubled(items: List<JsonObject>, trouble: (JsonObject) -> Trouble?): List<Triple<String, String, Trouble>> =
    items
      .mapNotNull { o ->
        val meta = o["metadata"] as? JsonObject
        fun field(key: String) = (meta?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
        trouble(o)?.let { Triple(field("namespace"), field("name"), it) }
      }
      .sortedWith(compareBy({ !it.third.failing }, { it.first }, { it.second }))
}
