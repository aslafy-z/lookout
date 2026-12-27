package casa.nerds.lookout.data

import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.ReaderRestart
import casa.nerds.lookout.kube.WriteAction

/**
 * What a change sent to the API server makes stale beyond the page that sent it, which reads its
 * object again itself: the shared lists that Now, Machines and a machine's page show ([of]), the
 * list Now watches for that kind ([watch]), and what Now holds of an integration ([module]).
 */
object AfterWrite {
  enum class Shared {
    NODES,
    PODS,

    /** The workloads short of pods. */
    WORKLOADS,

    /** The runs of the CronJobs. */
    JOBS,

    /** The CronJobs themselves: their schedules, and whether they are suspended. */
    CRON_JOBS,

    /** The claims without their volume. */
    CLAIMS,

    /** The admission webhooks and policies. */
    ADMISSION,
  }

  private val POD_MAKERS = setOf(Shared.PODS, Shared.WORKLOADS)

  fun of(action: WriteAction): Set<Shared> =
    when (action) {
      is WriteAction.Cordon -> setOf(Shared.NODES)
      is WriteAction.Restart, is WriteAction.Rollback, is WriteAction.RolloutPause, is WriteAction.Scale, is ReaderRestart -> POD_MAKERS
      is WriteAction.Edit -> edited(action.path)
      is WriteAction.EditYaml -> edited(action.path)
      is WriteAction.RunCronJob -> setOf(Shared.PODS, Shared.JOBS)
      is WriteAction.Delete ->
        if (action.kind == "Node" && action.group.isNullOrEmpty()) setOf(Shared.NODES, Shared.PODS) else listed(resource(action.path))
      is WriteAction.CronSuspend -> setOf(Shared.CRON_JOBS)
      is WriteAction.Evict, is WriteAction.DeleteNodeShell -> setOf(Shared.PODS)
      is ModuleWrite -> if (action.movesPods) setOf(Shared.PODS) else emptySet()
      else -> emptySet()
    }

  /** The list Now watches for the trouble of the object [action] changes, null when it watches none of its kind. */
  fun watch(action: WriteAction): ClusterWatch? =
    when (action) {
      is WriteAction.AutoscalerRange -> ClusterWatch.AUTOSCALERS
      is WriteAction.CronSuspend -> ClusterWatch.RUNS
      is WriteAction.Edit -> ClusterWatch.of(resource(action.path))
      is WriteAction.EditYaml -> ClusterWatch.of(resource(action.path))
      is WriteAction.Delete -> ClusterWatch.of(resource(action.path))
      else -> null
    }

  /** The integration whose objects [action] changes, null for none that Now follows. */
  fun module(action: WriteAction): IntegrationKind? =
    when (action) {
      is ModuleWrite -> action.module
      is WriteAction.Edit -> follower(action.path)
      is WriteAction.EditYaml -> follower(action.path)
      is WriteAction.Delete -> follower(action.path)
      else -> null
    }

  /** A pod's own change moves nothing a list shows. */
  private fun edited(path: String): Set<Shared> = resource(path).let { if (it == "/pods") emptySet() else listed(it) }

  private fun listed(resource: String): Set<Shared> =
    when (resource) {
      "/nodes" -> setOf(Shared.NODES)
      "/pods" -> setOf(Shared.PODS)
      "apps/deployments", "apps/statefulsets", "apps/daemonsets", "apps/replicasets" -> POD_MAKERS
      "batch/jobs" -> setOf(Shared.PODS, Shared.JOBS)
      "batch/cronjobs" -> setOf(Shared.CRON_JOBS, Shared.JOBS)
      "/persistentvolumeclaims" -> setOf(Shared.CLAIMS)
      "admissionregistration.k8s.io/validatingwebhookconfigurations",
      "admissionregistration.k8s.io/mutatingwebhookconfigurations" -> setOf(Shared.ADMISSION)
      else -> emptySet()
    }

  /** Of the integrations that share the group of the object at [path], the one that lists its kind. */
  private fun follower(path: String): IntegrationKind? {
    val group = group(path).ifEmpty { return null }
    val followers = IntegrationModules.all.filter { group in it.watched }
    return (followers.firstOrNull { m -> m.lists.any { "${it.group}/${it.resource}" == resource(path) } } ?: followers.firstOrNull())?.kind
  }

  /** The group of the object at [path], empty for the core one. */
  private fun group(path: String): String = path.split('/').let { if (it.getOrNull(1) == "apis") it[2] else "" }

  /** The collection of the object at [path], as `group/plural`. */
  private fun resource(path: String): String = "${group(path)}/${path.substringBeforeLast('/').substringAfterLast('/')}"
}
