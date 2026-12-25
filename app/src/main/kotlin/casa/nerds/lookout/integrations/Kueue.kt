package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Kueue: queues that hold Jobs back until there is room for them. A Job asks for the LocalQueue of
 * its namespace, which feeds a ClusterQueue, which has the quotas. What stands in the queue is a
 * Workload, made for the Job: while it waits the Job is suspended, and only the Workload says why.
 */
object Kueue {
  const val GROUP = "kueue.x-k8s.io"
  const val CLUSTER_QUEUE = "ClusterQueue"
  const val CLUSTER_QUEUES = "clusterqueues"
  const val LOCAL_QUEUE = "LocalQueue"
  const val LOCAL_QUEUES = "localqueues"
  const val WORKLOAD = "Workload"
  const val WORKLOADS = "workloads"

  /** The label by which an object asks for a queue, and the one its Workload has: the uid of that object. */
  const val QUEUE = "$GROUP/queue-name"
  const val JOB_UID = "$GROUP/job-uid"

  /** Why a LocalQueue lets nothing in when that is due to its ClusterQueue, which tells why. */
  private const val BEHIND = "ClusterQueueIsInactive"

  /** Why a queue lets nothing in as a person said so, or another object does. */
  private val TOLD = setOf("Stopped", "Terminating", BEHIND)

  /** Why a Workload waits, when no wait will do: it asks for more than the queue has in all, or for what it does not have. */
  private val NEVER = setOf("ExceedsMaxQuota", "NoMatchingFlavor", "Misconfigured")

  /** What stands before the reason in the words of the scheduler. */
  private val PREFIX = Regex("couldn't assign flavors to pod set \\S+: |^Can't admit new workloads: ")

  /** A Workload let in sooner than this did not wait. */
  private val AT_ONCE: Duration = Duration.ofSeconds(10)

  /** Where a Workload is, and [why] while it does not run; [over] once it ended. */
  data class Standing(val said: Txt, val why: Txt? = null, val health: PageHealth? = null, val over: Boolean = false)

  fun standing(workload: JsonObject): Standing {
    val finished = workload.condition("Finished")
    val reserved = workload.condition("QuotaReserved")
    return when {
      finished.isTrue() -> if (finished.text("reason") == "Failed") Standing(txt(R.string.kq_failed), said(finished), PageHealth.FAIL, over = true) else Standing(txt(R.string.kq_finished), over = true)
      workload.text("spec", "active") == "false" -> Standing(txt(R.string.kq_out), said(workload.condition("Evicted")), PageHealth.WARN)
      workload.condition("Admitted").isTrue() -> Standing(letIn(workload))
      reserved.isTrue() -> Standing(txt(R.string.kq_checks), checks(workload), PageHealth.PENDING)
      never(reserved) -> Standing(txt(R.string.kq_never), said(reserved), PageHealth.WARN)
      else -> Standing(txt(R.string.kq_waits), said(reserved), PageHealth.PENDING)
    }
  }

  /** A scheduler that tries several flavors gives the reason of each: one with quota in use may still free up. */
  private fun never(reserved: JsonElement?): Boolean =
    reserved.text("reason") in NEVER || reserved.text("message").orEmpty().let { "> maximum capacity" in it && "insufficient unused quota" !in it }

  private fun said(condition: JsonElement?): Txt? = condition.text("message")?.replace(PREFIX, "")?.trim()?.removeSuffix(".")?.ifEmpty { null }?.let(::raw)

  /** How long [workload] waited; not told of one put back since, whose wait started again. */
  private fun letIn(workload: JsonObject): Txt {
    val made = time(workload.at("metadata", "creationTimestamp"))
    val at = time(workload.condition("Admitted")?.at("lastTransitionTime"))
    if (made == null || at == null || workload.condition("Evicted") != null) return txt(R.string.kq_in)
    val waited = Duration.between(made, at)
    return if (waited < AT_ONCE) txt(R.string.kq_in_at_once) else txt(R.string.kq_in_after, ObjectFacts.age(waited))
  }

  /** The checks [workload] waits for, each with what it says. */
  private fun checks(workload: JsonObject): Txt? =
    workload
      .list("status", "admissionChecks")
      .filter { it.text("state") != "Ready" }
      .map { c -> listOfNotNull(c.text("name"), c.text("message")?.ifEmpty { null }).joinToString(": ") }
      .takeIf { it.isNotEmpty() }
      ?.let { raw(it.joinToString("\n")) }

  /** What is said of [queue], a LocalQueue or a ClusterQueue, that a person stopped; null while it takes Workloads. */
  private fun stopped(queue: JsonObject): Txt? =
    when (queue.text("spec", "stopPolicy")) {
      "Hold" -> txt(R.string.kq_hold)
      "HoldAndDrain" -> txt(R.string.kq_drain)
      else -> null
    }

  /** Why [queue] lets nothing in though nobody stopped it: the ClusterQueue of a LocalQueue does not exist, a flavor is missing. Null when it does, or is not read yet. */
  fun closed(queue: JsonObject): Txt? {
    val active = queue.condition("Active") ?: return null
    if (active.text("status") != "False" || active.text("reason") in TOLD || stopped(queue) != null) return null
    return if (active.text("reason") == "ClusterQueueDoesNotExist") txt(R.string.kq_no_cluster_queue, queue.text("spec", "clusterQueue").orEmpty()) else said(active) ?: txt(R.string.kq_closed)
  }

  /** How many Workloads wait in [queue]. */
  fun waiting(queue: JsonObject): Int = queue.text("status", "pendingWorkloads")?.toIntOrNull() ?: 0

  private fun counts(queue: JsonObject) = listOfNotNull(queue.text("status", "admittedWorkloads")?.let { stat(it, R.string.stat_kq_in) }, queue.text("status", "pendingWorkloads")?.let { stat(it, R.string.stat_kq_waiting) })

  /** The objects a page lists beside its own, or why they are not known. */
  data class Read(val items: List<JsonObject> = emptyList(), val failed: ReadFailure? = null)

  /** A LocalQueue: what waits in it and why, first those that wait. */
  fun localQueue(queue: JsonObject, workloads: Read? = null): KindPage {
    val closed = closed(queue) ?: if (stopped(queue) == null && queue.condition("Active").text("reason") == BEHIND) txt(R.string.kq_behind) else null
    val name = queue.text("metadata", "name")
    val inside = workloads?.items.orEmpty().filter { it.text("spec", "queueName") == name }.map { it to standing(it) }.filterNot { (_, at) -> at.over }
    return KindPage(
      counts(queue),
      listTitle = workloads?.let { txt(R.string.list_kq_workloads) },
      entries =
        inside.sortedWith(compareBy<Pair<JsonObject, Standing>>({ (_, at) -> at.health == null }, { (w, _) -> w.text("metadata", "creationTimestamp") })).map { (w, at) ->
          val owner = ObjectFacts.controller(w)
          Entry(
            owner?.name ?: w.text("metadata", "name").orEmpty(),
            told(at),
            ok = if (at.health == null) true else null,
            target = owner?.let { Ref(it.kind, w.namespace(), it.name, it.group.orEmpty()) } ?: Ref(WORKLOAD, w.namespace(), w.text("metadata", "name").orEmpty(), GROUP),
            look = at.health == PageHealth.WARN,
          )
        },
      headline = closed?.let { txt(R.string.kq_closed) },
      problem = closed,
      health = PageHealth.WARN.takeIf { closed != null },
      links = listOfNotNull(queue.text("spec", "clusterQueue")?.let { txt(R.string.link_kq_cluster_queue) to Ref(CLUSTER_QUEUE, null, it, GROUP) }),
      empty = workloads?.let { txt(R.string.kq_empty) },
      failed = workloads?.failed,
      stopped = stopped(queue),
    )
  }

  private fun told(at: Standing): Txt = listOfNotNull(at.said, at.why).joined(" · ")

  /** A ClusterQueue: what is taken of each of its quotas, who may use it, and the LocalQueues that feed it. */
  fun clusterQueue(queue: JsonObject, locals: Read? = null): KindPage {
    val closed = closed(queue)
    val name = queue.text("metadata", "name")
    val spec = queue.at("spec")
    val feeding = locals?.items.orEmpty().filter { it.text("spec", "clusterQueue") == name }.sortedWith(compareBy({ it.namespace() }, { it.text("metadata", "name") }))
    return KindPage(
      counts(queue),
      listOfNotNull(
        row(R.string.label_namespaces, namespaces(spec.at("namespaceSelector"))),
        (spec.text("cohortName") ?: spec.text("cohort"))?.ifEmpty { null }?.let { row(R.string.label_kq_cohort, it) },
        if (spec.text("queueingStrategy") == "StrictFIFO") row(R.string.label_kq_order, txt(R.string.kq_strict)) else null,
      ),
      txt(R.string.list_kq_quotas),
      quotas(queue),
      headline = closed?.let { txt(R.string.kq_closed) },
      problem = closed,
      health = PageHealth.WARN.takeIf { closed != null },
      lists =
        listOfNotNull(
          locals?.let {
            EntryList(
              "local-queues",
              txt(R.string.list_kq_local),
              feeding.map { q ->
                val (namespace, local) = Attention.named(q)
                Entry(local, listOfNotNull(raw(namespace), waiting(q).takeIf { it > 0 }?.let { txt(R.string.kq_waiting, it) }).joined(" · "), target = Ref(LOCAL_QUEUE, namespace, local, GROUP))
              },
              empty = txt(R.string.kq_no_local),
            )
          }
        ),
      failed = locals?.failed,
      stopped = stopped(queue),
    )
  }

  /** None at all may use a ClusterQueue without a selector, every one with an empty one. */
  private fun namespaces(selector: JsonElement?): Txt = LabelSelectors.text(selector)?.let(::raw) ?: txt(if (selector is JsonObject) R.string.kq_every else R.string.kq_none)

  /** Each resource the flavors of [queue] have a quota of: what is reserved of it, and what of that is lent by its cohort. */
  private fun quotas(queue: JsonObject): List<Entry> {
    val groups = queue.list("spec", "resourceGroups")
    val flavors = groups.flatMap { it.list("flavors") }
    val taken = queue.list("status", "flavorsReservation").associateBy { it.text("name") }
    return flavors.flatMap { flavor ->
      flavor.list("resources").mapNotNull { r ->
        val resource = r.text("name") ?: return@mapNotNull null
        val quota = r.text("nominalQuota") ?: return@mapNotNull null
        val use = taken[flavor.text("name")].list("resources").firstOrNull { it.text("name") == resource }
        val reserved = txt(R.string.kq_reserved, ContainerResources.inUnitOf(quota, use.text("total") ?: "0"), quota)
        val borrowed = use.text("borrowed")?.takeIf { it != "0" }?.let { txt(R.string.kq_borrowed, ContainerResources.inUnitOf(quota, it)) }
        Entry(resource, listOfNotNull(reserved, borrowed, flavor.text("name")?.takeIf { flavors.size > 1 }?.let(::raw)).joined(" · "))
      }
    }
  }

  /** A Workload: where it is in its queue, what its pods ask for, and how often it was put back. */
  fun workload(obj: JsonObject): KindPage {
    val at = standing(obj)
    val priority = listOfNotNull(obj.text("spec", "priorityClassRef", "name") ?: obj.text("spec", "priorityClassName")?.ifEmpty { null }, obj.text("spec", "priority")?.takeIf { it != "0" })
    val back = obj.list("status", "schedulingStats", "evictions").mapNotNull { e -> e.text("count")?.let { "$it × ${e.text("reason").orEmpty()}" } }
    return KindPage(
      rows =
        listOfNotNull(
          priority.takeIf { it.isNotEmpty() }?.let { row(R.string.label_priority, it.joinToString(" · ")) },
          back.takeIf { it.isNotEmpty() }?.let { row(R.string.label_kq_put_back, it.joinToString()) },
        ),
      listTitle = txt(R.string.list_kq_asks),
      entries = obj.list("spec", "podSets").map { asks(it, obj) },
      headline = at.said,
      problem = at.why,
      health = at.health,
      links =
        listOfNotNull(
          obj.text("spec", "queueName")?.ifEmpty { null }?.let { txt(R.string.link_kq_queue) to Ref(LOCAL_QUEUE, obj.namespace(), it, GROUP) },
          obj.text("status", "admission", "clusterQueue")?.let { txt(R.string.link_kq_cluster_queue) to Ref(CLUSTER_QUEUE, null, it, GROUP) },
        ),
    )
  }

  /** The pods of one [set] of [workload] and what they ask for together: as reserved for them, else as Kueue counts it while they wait. */
  private fun asks(set: JsonElement, workload: JsonObject): Entry {
    val name = set.text("name").orEmpty()
    val given = workload.list("status", "admission", "podSetAssignments").firstOrNull { it.text("name") == name }
    val asked = given.at("resourceUsage") ?: workload.list("status", "resourceRequests").firstOrNull { it.text("name") == name }.at("resources")
    val amounts = (asked as? JsonObject).orEmpty().mapNotNull { (resource, amount) -> (amount as? JsonPrimitive)?.let { "$resource ${it.content}" } }
    val flavors = (given.at("flavors") as? JsonObject).orEmpty().values.mapNotNull { it.text() }.distinct()
    val count = set.text("count")?.toIntOrNull()
    return Entry(name, listOfNotNull(count?.let { plural(R.plurals.kq_pods, it, it) }, (amounts + flavors).takeIf { it.isNotEmpty() }?.let { raw(it.joinToString(" · ")) }).joined(" · "))
  }

  /** For the page of an object that asks for the LocalQueue [queue] of its [namespace]: where its [workload] is; null for one not made yet. */
  fun asked(queue: String, namespace: String, workload: JsonObject?): Entry? {
    val at = workload?.let(::standing) ?: return null
    return if (at.over) null else Entry(queue, told(at), ok = if (at.health == PageHealth.WARN) false else null, target = Ref(LOCAL_QUEUE, namespace, queue, GROUP))
  }
}
