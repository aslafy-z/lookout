package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The kind a CustomResourceDefinition defines, as its page lists the objects of it: [type] at the
 * version listed (the stored one when it is served, else the first served one), null when no
 * version is served. [unserved] says why its objects cannot be listed (no version served, the
 * definition not established); [webhook] names the conversion webhook every list goes through,
 * when there is one.
 */
data class CustomKind(val kind: String, val group: String, val plural: String, val namespaced: Boolean, val type: ResourceType?, val unserved: Txt?, val webhook: String?) {
  /**
   * The type the list is read at: the version the [catalog] prefers when it lists the kind (the
   * one `kubectl get` reads), else [type]. A catalog not read yet, or read before the kind came,
   * leaves [type].
   */
  fun listed(catalog: ApiCatalog?): ResourceType? {
    if (type == null) return null
    return catalog?.kinds?.firstOrNull { it.kind == kind && it.type.group == group }?.type ?: type
  }
}

/** How an object of a custom kind does, as far as its status tells. */
enum class InstanceHealth {
  OK,
  PENDING,

  /** It answers and asks for a look: a schedule whose last backup was partial. */
  LOOK,
  FAIL,
}

/** One object of a custom kind on its list: where it is, its health (null when its status tells none) and, when not as expected, why. */
data class Instance(val namespace: String?, val name: String, val health: InstanceHealth?, val state: Txt?)

/** The objects of a custom kind as read: [rows], and [total] in the cluster, more than the rows when the read stopped at its cap ([more]). */
data class InstanceList(val rows: List<Instance>, val total: Int, val more: Boolean = false) {
  /** The one namespace every object is in, said once over the list instead of on each row; null when they are in several, or none. */
  val sharedNamespace: String? by lazy { rows.mapTo(HashSet()) { it.namespace }.singleOrNull() }

  companion object {
    /** The lists of several namespaces (credentials that may not list the whole cluster) as one. */
    fun join(lists: List<InstanceList>): InstanceList = InstanceList(lists.flatMap { it.rows }, lists.sumOf { it.total }, lists.any { it.more })
  }
}

/**
 * The objects of the kind a CustomResourceDefinition defines: the kind read from the definition,
 * the health of one object from its status, and the paged read of the list.
 */
object CustomKinds {
  /**
   * Objects asked for in one call. Some kinds weigh hundreds of kB an object (an Argo CD
   * Application's resources and history), and a page is decoded whole: a small page keeps that
   * within a phone's heap.
   */
  const val PAGE = 50

  /** Objects read at most: past it the list says how many it left out. */
  const val CAP = 2000

  /** The kind the CustomResourceDefinition [crd] defines; null for any other object. */
  fun of(crd: JsonObject): CustomKind? {
    if (crd.text("kind") != null && crd.text("kind") != "CustomResourceDefinition") return null
    val spec = crd["spec"] as? JsonObject ?: return null
    val group = spec.text("group") ?: return null
    val kind = spec.text("names", "kind") ?: return null
    val plural = spec.text("names", "plural") ?: return null
    val namespaced = spec.text("scope") != "Cluster"
    val versions = (spec["versions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val served = versions.filter { it.text("served") == "true" }
    val version = (served.firstOrNull { it.text("storage") == "true" } ?: served.firstOrNull())?.text("name")
    val conditions = ObjectFacts.conditions(crd)
    // Names refused or a definition not established yet: the API server serves none of its objects.
    val refused = conditions.firstOrNull { (it.type == "NamesAccepted" || it.type == "Established") && it.status == "False" }
    val unserved =
      when {
        version == null -> txt(R.string.instances_no_version, kind)
        refused != null -> txt(R.string.instances_not_established, kind, raw(refused.message ?: refused.reason ?: refused.type))
        else -> null
      }
    val webhook =
      spec.takeIf { it.text("conversion", "strategy") == "Webhook" }?.let {
        val service = it.at("conversion", "webhook", "clientConfig", "service")
        service?.let { s -> listOfNotNull(s.text("namespace"), s.text("name")).joinToString("/") } ?: it.text("conversion", "webhook", "clientConfig", "url")
      }
    return CustomKind(kind, group, plural, namespaced, version?.let { ResourceType(kind, group, it, plural, namespaced) }, unserved, webhook)
  }

  /**
   * One object of a list: its health from its Ready condition, else from a condition named after
   * a problem or one that says it is available, else from its phase ([word]), else as a snapshot tells
   * it ([VolumeSnapshots.state]) or a volume on its way to a node ([VolumeAttachments.state]), else
   * from the worst of its conditions; an object being deleted is under way, unless a node keeps the volume. What is as expected says
   * nothing; a Lease names who holds it.
   */
  fun instance(obj: JsonObject): Instance {
    val namespace = obj.text("metadata", "namespace")
    val name = obj.text("metadata", "name").orEmpty()
    if (obj.text("metadata", "deletionTimestamp") != null) {
      VolumeAttachments.state(obj)?.problem?.let { return Instance(namespace, name, InstanceHealth.FAIL, it) }
      return Instance(namespace, name, InstanceHealth.PENDING, txt(R.string.instances_deleting))
    }
    val conditions = ObjectFacts.conditions(obj)
    val said = { c: Condition -> c.message ?: c.reason }
    conditions.firstOrNull { it.type == "Ready" }?.let { ready ->
      return when (ready.status) {
        "True" -> Instance(namespace, name, InstanceHealth.OK, null)
        // Not ready while it works (cert-manager issuing, a controller reconciling) is under way, not broken.
        "False" ->
          if (conditions.none { it.trouble && it.status == "True" } && conditions.any { it.type in WORKING && it.status == "True" && it.reason != RETRYING }) Instance(namespace, name, InstanceHealth.PENDING, said(ready)?.let(::raw) ?: txt(R.string.instances_not_ready))
          else Instance(namespace, name, InstanceHealth.FAIL, said(ready)?.let(::raw) ?: txt(R.string.instances_not_ready))
        else -> Instance(namespace, name, InstanceHealth.PENDING, said(ready)?.let(::raw) ?: txt(R.string.instances_ready_unknown))
      }
    }
    conditions.firstOrNull(::bad)?.let { bad ->
      return Instance(namespace, name, InstanceHealth.FAIL, raw(said(bad) ?: bad.type))
    }
    if (conditions.any { it.type in AVAILABLE && it.status == "True" }) return Instance(namespace, name, InstanceHealth.OK, null)
    // Argo CD writes an app's health apart, with no Ready condition nor phase; a missing app counts as degraded, as on its page.
    obj.text("status", "health", "status")?.takeIf { it.isNotEmpty() }?.let { health ->
      return when (health) {
        "Healthy" -> Instance(namespace, name, InstanceHealth.OK, null)
        "Degraded", "Missing" -> Instance(namespace, name, InstanceHealth.FAIL, raw(obj.text("status", "health", "message") ?: health))
        "Progressing" -> Instance(namespace, name, InstanceHealth.PENDING, raw(obj.text("status", "health", "message") ?: health))
        else -> Instance(namespace, name, null, raw(health))
      }
    }
    val word =
      word(obj)
        ?: return when (val told = VolumeSnapshots.state(obj) ?: VolumeAttachments.state(obj)) {
          null -> Leases.holder(obj)?.let { Instance(namespace, name, null, raw(it)) } ?: worst(namespace, name, conditions)
          else ->
            when (told.health) {
              null -> Instance(namespace, name, InstanceHealth.OK, null)
              PageHealth.PENDING -> Instance(namespace, name, InstanceHealth.PENDING, told.headline)
              else -> Instance(namespace, name, InstanceHealth.FAIL, told.problem)
            }
        }
    return when (word.lowercase()) {
      in OK_PHASES -> Instance(namespace, name, InstanceHealth.OK, null)
      in PENDING_PHASES -> Instance(namespace, name, InstanceHealth.PENDING, raw(word))
      in FAILED_PHASES -> Instance(namespace, name, InstanceHealth.FAIL, raw(listOfNotNull(word, WHY.firstNotNullOfOrNull { obj.text("status", it)?.ifEmpty { null } }).joinToString(": ")))
      else -> Instance(namespace, name, null, raw(word))
    }
  }

  /** The one word the status of [obj] has for its state, under the name its operator gave the field; null for none. */
  fun word(obj: JsonObject): String? = STATES.firstNotNullOfOrNull { obj.text("status", it)?.ifEmpty { null } }

  /** An object that tells its state in conditions alone, none of which heads the others: as the worst of them reads, and fine when all of them are and one says more than that it was applied. */
  private fun worst(namespace: String?, name: String, conditions: List<Condition>): Instance {
    val worst = ConditionReadings.of(conditions).firstOrNull() ?: return Instance(namespace, name, null, null)
    val said = joined(": ", worst.short, (worst.message ?: worst.reason)?.let(::raw))
    return when (worst.verdict) {
      Verdict.BROKEN -> Instance(namespace, name, InstanceHealth.FAIL, said)
      Verdict.LOOK -> Instance(namespace, name, InstanceHealth.LOOK, said)
      Verdict.WAITING -> Instance(namespace, name, InstanceHealth.PENDING, said)
      Verdict.FINE -> Instance(namespace, name, InstanceHealth.OK.takeUnless { conditions.all { it.type in APPLIED } }, null)
    }
  }

  /**
   * One object of a list, as the [page] Lookout has for its kind tells it: a route its Gateway refused, whose
   * status has neither a Ready condition nor a phase. A page with nothing wrong to tell never makes a row healthy:
   * it is made from this object alone, so it may wait for an answer or for what is beside. The row keeps the health
   * the status tells, else has the words of the page. One stopped on purpose says so, whatever its status was then.
   */
  fun instance(obj: JsonObject, page: KindPage?): Instance {
    val own = instance(obj)
    if (page == null || (page.headline == null && page.health == null) || obj.text("metadata", "deletionTimestamp") != null) return own
    val state = ObjectStates.designed(ObjectStates.custom(obj), page)
    val told = PageHealth.of(state.health, state.problem)
    if (page.stopped != null && told != PageHealth.FAIL && told != PageHealth.WARN) return own.copy(health = null, state = page.stopped)
    return when (told) {
      PageHealth.FAIL -> own.copy(health = InstanceHealth.FAIL, state = state.problem ?: state.headline)
      PageHealth.WARN -> own.copy(health = InstanceHealth.LOOK, state = state.problem ?: state.headline)
      PageHealth.PENDING -> own.copy(health = InstanceHealth.PENDING, state = state.problem ?: own.state ?: state.headline)
      null -> if (own.health == null) own.copy(state = own.state ?: page.headline) else own
    }
  }

  /**
   * Which of [conditions] decides the health [instance] gives: Ready, else one that says
   * something is wrong, else one that says it serves, else that it was applied. Null when none does.
   */
  fun deciding(conditions: List<Condition>): Condition? =
    conditions.firstOrNull { it.type == "Ready" }
      ?: conditions.firstOrNull(::bad)
      ?: conditions.firstOrNull { it.type in AVAILABLE }
      ?: conditions.firstOrNull { it.type in APPLIED }

  private fun bad(c: Condition): Boolean = (c.trouble && c.status == "True") || ((c.type in AVAILABLE || c.type in APPLIED) && c.status == "False")

  /** Worst first (failing, then to look at, then under way), then by namespace and name: what needs a look is at the top of a long list. */
  fun sorted(rows: List<Instance>): List<Instance> = rows.sortedWith(compareBy<Instance> { rank(it.health) }.thenBy { it.namespace.orEmpty() }.thenBy { it.name })

  private fun rank(health: InstanceHealth?) =
    when (health) {
      InstanceHealth.FAIL -> 0
      InstanceHealth.LOOK -> 1
      InstanceHealth.PENDING -> 2
      else -> 3
    }

  /**
   * The line over the list: where the objects are (all in one namespace, or in how many) and how
   * many fail, ask for a look or are under way. Null when it has nothing to say: objects without namespaces that
   * are all as expected.
   */
  fun summary(list: InstanceList): Txt? {
    if (list.rows.isEmpty()) return null
    val shared = list.sharedNamespace
    val namespaces = list.rows.mapNotNullTo(HashSet()) { it.namespace }.size
    val where =
      when {
        shared != null -> txt(R.string.instances_all_in, shared)
        namespaces > 1 -> plural(R.plurals.instances_namespaces, namespaces, namespaces)
        else -> null
      }
    val failing = list.rows.count { it.health == InstanceHealth.FAIL }.takeIf { it > 0 }?.let { plural(R.plurals.instances_failing, it, it) }
    val look = list.rows.count { it.health == InstanceHealth.LOOK }.takeIf { it > 0 }?.let { plural(R.plurals.instances_look, it, it) }
    val pending = list.rows.count { it.health == InstanceHealth.PENDING }.takeIf { it > 0 }?.let { plural(R.plurals.instances_pending, it, it) }
    return joined(" · ", where, failing, look, pending)
  }

  /** What a list stopped at its cap says under its rows. */
  fun capped(list: InstanceList): Txt? =
    when {
      !list.more -> null
      list.total > list.rows.size -> txt(R.string.instances_capped, list.rows.size, list.total)
      else -> txt(R.string.instances_capped_more, list.rows.size)
    }

  /**
   * The objects at [path] (a list of one namespace or of the whole cluster), read [pageSize] at a
   * time with [read] and kept as rows only, up to [cap]. The total counts what the API server
   * says remains past the cap. [page] is what the page of the kind says of an object, for one
   * Lookout has a page for; an object it cannot read is told as those of any kind are.
   */
  suspend fun readPages(
    path: String,
    pageSize: Int = PAGE,
    cap: Int = CAP,
    budget: AtomicInteger? = null,
    page: (JsonObject) -> KindPage? = { null },
    read: suspend (String) -> JsonObject,
  ): InstanceList {
    val rows = ArrayList<Instance>()
    var next: String? = null
    var restarted = false
    while (true) {
      val chunk =
        try {
          read("$path?limit=$pageSize" + (next?.let { "&continue=" + URLEncoder.encode(it, "UTF-8") } ?: ""))
        } catch (e: KubeApiException) {
          // A long list can outlast its continue token (410 Gone once etcd compacted): it starts again once.
          if (e.code != 410 || next == null || restarted) throw e
          restarted = true
          budget?.addAndGet(rows.size)
          rows.clear()
          next = null
          continue
        }
      val before = rows.size
      (chunk["items"] as? JsonArray).orEmpty().mapNotNullTo(rows) { item -> (item as? JsonObject)?.let { obj -> instance(obj, runCatching { page(obj) }.getOrNull()) } }
      // The namespaces of one list share one cap ([budget]): read side by side, they stop together.
      val spent = budget?.addAndGet(-(rows.size - before))?.let { it <= 0 } ?: false
      next = chunk.text("metadata", "continue")?.takeIf { it.isNotEmpty() }
      if (next == null) return InstanceList(rows, rows.size)
      if (rows.size >= cap || spent) {
        val remaining = chunk.text("metadata", "remainingItemCount")?.toIntOrNull()
        return InstanceList(rows, rows.size + (remaining ?: 0), more = true)
      }
    }
  }

  /** How many objects a list of one item at most ([readPages] with a page of 1) says there are; null when it is cut short and does not say. */
  fun count(page: JsonObject): Int? {
    val items = (page["items"] as? JsonArray)?.size ?: 0
    val more = !page.text("metadata", "continue").isNullOrEmpty()
    val remaining = page.text("metadata", "remainingItemCount")?.toIntOrNull()
    return when {
      remaining != null -> items + remaining
      more -> null
      else -> items
    }
  }

  /** Conditions True while a controller works on an object that is not ready yet. */
  private val WORKING = setOf("Issuing", "Reconciling", "Progressing")

  /** Flux's reason for Reconciling while it tries again after a failure: that is still failing. */
  private const val RETRYING = "ProgressingWithRetry"

  /** Conditions that say the object serves, as Ready does on others. */
  private val AVAILABLE = setOf("Available", "Healthy")

  /** Conditions that say what the object asks for is in place: their being true tells no health, their being false is a failure. */
  private val APPLIED = setOf("Synced", "Established")

  private val OK_PHASES = setOf("running", "ready", "active", "bound", "succeeded", "completed", "complete", "healthy", "available", "established", "deployed", "synced", "operational", "valid", "attached")

  /** The fields of a status that hold one word for the state of the object. */
  private val STATES = listOf("phase", "state", "updateStatus")

  /** Those that say why it is what it is. */
  private val WHY = listOf("message", "reason")

  private val PENDING_PHASES =
    setOf("pending", "progressing", "inprogress", "provisioning", "creating", "starting", "initializing", "deleting", "terminating", "unknown", "new", "queued", "waiting", "reconciling", "updating", "expanding", "processing", "attaching", "detaching", "waiting-for-identity", "regenerating", "restoring")

  private val FAILED_PHASES = setOf("failed", "error", "degraded", "unhealthy", "crashloopbackoff", "partiallyfailed", "failedvalidation", "unavailable", "lost", "invalid", "expired", "errored", "not-ready", "notready", "faulted")
}
