package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.Services
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Health
import kotlinx.serialization.json.JsonObject

/**
 * How the lists of an object's page are ordered and cut: worst first, so what fails is never
 * behind the cut, and [CAP] rows before "See all", which opens Search where it can list the same
 * objects and unfolds the rest in place where it cannot.
 */
object ObjectLists {

  /** Rows a list shows before "See all", as Search shows its recent objects. */
  const val CAP = 5

  /** The glyph of a pod: red for what fails, amber for one no node takes, the ring for one that starts, stops or is not ready yet; none for one that was replaced. */
  fun health(p: KubePod): Health? =
    when {
      p.replaced -> null
      p.problem != null -> Health.FAIL
      p.status.phase == "Succeeded" -> Health.OK
      p.isUnschedulable -> Health.WARN
      p.status.phase != "Running" || p.metadata.deletionTimestamp != null -> Health.PENDING
      p.heldOut -> Health.PENDING
      // A container that ended well beside one that runs is as expected.
      p.status.containerStatuses.all { it.ready || it.completed } -> Health.OK
      else -> Health.PENDING
    }

  /** What the row of [p] says under its name: what is wrong with it, or else its phase, then its machine, by which the pods of one list are told apart. */
  fun line(p: KubePod): String = listOfNotNull(p.problem ?: p.status.phase, p.spec.nodeName).joinToString(" · ")

  /** [pods] failing first, then those not ready, the ready ones, then what is left of those that were replaced, by name within each. */
  fun pods(pods: List<KubePod>): List<KubePod> = pods.sortedWith(compareBy<KubePod> { p -> health(p)?.let(RANK::getValue) ?: RANK.size }.thenBy { it.metadata.name })

  /** The entries of a kind's list, the failing ones first, then those that need a look, in their order otherwise. */
  fun entries(entries: List<Entry>): List<Entry> = entries.sortedBy { if (it.ok == false && !it.look) 0 else if (it.look) 1 else 2 }

  /** The Search query that lists the pods of [key], a workload or a Job: what it owns, at any depth. */
  fun podsQuery(key: ObjectKey): String = listOfNotNull("kind:pod", "of:" + Search.short(key.kind) + "/" + key.name, key.namespace?.let { "ns:$it" }).joinToString(" ", postfix = " ")

  /** The Search query that lists the pods the Service [key], read as [service], picks by their labels. */
  fun pickedQuery(key: ObjectKey, service: JsonObject): String = (listOfNotNull("kind:pod", key.namespace?.let { "ns:$it" }) + Services.selector(service).map { (k, v) -> "$k=$v" }).joinToString(" ", postfix = " ")

  /**
   * The Search query that lists the entries of [key]'s page, where Search can name them: the
   * pods that mount a claim, the Jobs of a CronJob. Null where the list
   * stays in the page.
   */
  fun entriesQuery(key: ObjectKey): String? {
    if (!key.group.isNullOrEmpty()) return null
    val ns = key.namespace?.let { " ns:$it" }.orEmpty()
    return when (key.kind) {
      "PersistentVolumeClaim" -> "uses:pvc/${key.name}$ns "
      "CronJob" -> "kind:job of:cronjob/${key.name}$ns "
      else -> null
    }
  }

  private val RANK = mapOf(Health.FAIL to 0, Health.WARN to 1, Health.PENDING to 2, Health.OK to 3)
}
