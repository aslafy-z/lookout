package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.Endpoint
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Health

/**
 * How the lists of an object's page are ordered and cut: worst first, so what fails is never
 * behind the cut, and [CAP] rows before "See all", which opens Search where it can list the same
 * objects and unfolds the rest in place where it cannot.
 */
object ObjectLists {

  /** Rows a list shows before "See all", as Search shows its recent objects. */
  const val CAP = 5

  /** A pod's health on its row: failing, starting or not ready, or ready. */
  fun health(p: KubePod): Health = if (p.problem != null) Health.FAIL else if (p.status.containerStatuses.all { it.ready || it.completed }) Health.OK else Health.PENDING

  /** [pods] failing first, then those not ready, then the ready ones, by name within each. */
  fun pods(pods: List<KubePod>): List<KubePod> = pods.sortedWith(compareBy<KubePod> { RANK.getValue(health(it)) }.thenBy { it.metadata.name })

  /** The addresses of a Service, those not ready first, in their order otherwise. */
  fun endpoints(endpoints: List<Endpoint>): List<Endpoint> = endpoints.sortedBy { it.ready }

  /** The entries of a kind's list, the failing ones first, in their order otherwise. */
  fun entries(entries: List<Entry>): List<Entry> = entries.sortedBy { it.ok != false }

  /** The Search query that lists the pods of [key], a workload or a Job: what it owns, at any depth. */
  fun podsQuery(key: ObjectKey): String = listOfNotNull("kind:pod", "of:" + Search.short(key.kind) + "/" + key.name, key.namespace?.let { "ns:$it" }).joinToString(" ", postfix = " ")

  /**
   * The Search query that lists the entries of [key]'s page, where Search can name them: the
   * pods that mount a claim, the Jobs of a CronJob, what a namespace holds. Null where the list
   * stays in the page.
   */
  fun entriesQuery(key: ObjectKey): String? {
    if (!key.group.isNullOrEmpty()) return null
    val ns = key.namespace?.let { " ns:$it" }.orEmpty()
    return when (key.kind) {
      "PersistentVolumeClaim" -> "uses:pvc/${key.name}$ns "
      "CronJob" -> "kind:job of:cronjob/${key.name}$ns "
      "Namespace" -> "ns:${key.name} "
      else -> null
    }
  }

  private val RANK = mapOf(Health.FAIL to 0, Health.WARN to 1, Health.PENDING to 2, Health.OK to 3)
}
