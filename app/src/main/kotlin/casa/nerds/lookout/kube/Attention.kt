package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable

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
}
