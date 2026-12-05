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

  fun items(pods: List<KubePod>, nodes: List<KubeNode>, now: Instant): List<AttentionItem> {
    val failing =
      pods
        .filter { it.problem != null }
        .groupBy { it.workload }
        .map { (workload, group) ->
          AttentionItem.FailingWorkload(workload, group.first().problem!!, group.sumOf { it.restarts }, group.sortedByDescending { it.restarts })
        }
        .sortedByDescending { it.restarts }
    val unschedulable =
      pods
        .filter { it.isUnschedulable && (it.startedAt?.let { s -> Duration.between(s, now) > PENDING_GRACE } ?: true) }
        .groupBy { it.workload }
        .map { (workload, group) -> AttentionItem.Unschedulable(workload, group.first().unschedulableMessage, group) }
        .sortedBy { it.workload.name }
    val notReady = nodes.filterNot { it.isReady }.sortedBy { it.metadata.name }.map { AttentionItem.NodeNotReady(it) }
    return failing + notReady + unschedulable
  }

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
