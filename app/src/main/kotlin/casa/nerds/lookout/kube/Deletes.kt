package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** How many objects of [kind] there are. */
data class KindCount(val kind: String, val count: Int)

/**
 * What a delete takes with it, as the sheet says before it is confirmed. [owned] are the objects
 * it owns, at any depth, among the kinds Search indexes; [held] what a Namespace holds, among the
 * same kinds; [custom] the objects of the kind a CustomResourceDefinition defines, [customExact]
 * false when there are more than were counted. A claim has the pods that still mount it
 * ([mountedBy]) and the volume it is bound to with its reclaim policy. An Argo CD Application has
 * the resources it deployed by kind ([argoResources], from its status), and whether Argo CD
 * deletes them with it ([argoCascade]: its resources finalizer is set).
 */
data class DeleteScope(
  val owned: List<KindCount> = emptyList(),
  val held: List<KindCount>? = null,
  val custom: Int? = null,
  val customKind: String? = null,
  val customExact: Boolean = true,
  val mountedBy: List<String>? = null,
  /** Why [mountedBy] is not known: the credentials may not list the pods of the claim's namespace. */
  val mountedByRefused: ReadFailure? = null,
  val volume: String? = null,
  val reclaimPolicy: String? = null,
  val argoResources: List<KindCount>? = null,
  val argoCascade: Boolean = false,
  /** The kinds the index lacks because the credentials may not list them: not counted in [owned] or [held]. */
  val unlisted: List<String> = emptyList(),
  /** The kinds the index lacks because their read failed (a timeout, a 5xx): not counted either. */
  val unread: List<String> = emptyList(),
  /** Why nothing was counted: a list the index is made of was never read. [owned] and [held] then say nothing. */
  val uncounted: ReadFailure? = null,
)

/** The requests and the words of a delete of any kind. */
object Deletes {

  /** The custom resources counted for the sheet of a CustomResourceDefinition; past it the sheet says "more than". */
  const val COUNT_LIMIT = 500

  const val CRD_GROUP = "apiextensions.k8s.io"

  /**
   * The options of a delete, as kubectl sends them: what the object owns goes after it, in the
   * background. [uid] holds the delete to the object the page read, not one that took its name
   * since. [force] has the API server forget a pod at once (`gracePeriodSeconds=0`). With
   * [dryRun] they ask for a dry run themselves: the API server reads the options of a delete
   * from its body when it has one, and then ignores the `dryRun` of the query.
   */
  fun options(uid: String?, force: Boolean, dryRun: Boolean = false): String =
    buildJsonObject {
        put("apiVersion", "v1")
        put("kind", "DeleteOptions")
        put("propagationPolicy", "Background")
        if (force) put("gracePeriodSeconds", 0)
        uid?.takeIf { it.isNotEmpty() }?.let { putJsonObject("preconditions") { put("uid", it) } }
        if (dryRun) putJsonArray("dryRun") { add("All") }
      }
      .toString()

  /**
   * What the API server answered a delete with: null when the object is gone; else it stays,
   * being deleted, and the finalizers that hold it (none when only its grace period does).
   */
  fun stays(answer: JsonObject): List<String>? {
    if ((answer["kind"] as? JsonPrimitive)?.contentOrNull == "Status") return null
    val metadata = answer["metadata"] as? JsonObject ?: return null
    if (metadata["deletionTimestamp"] == null) return null
    return (metadata["finalizers"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
  }

  /** Whether a delete of this kind asks for its name to be typed: a Namespace or a CRD takes a lot with it. */
  fun typed(kind: String, group: String?): Boolean =
    (kind == "Namespace" && group.isNullOrEmpty()) || (kind == "CustomResourceDefinition" && group in setOf(null, CRD_GROUP))

  /**
   * Whether [kind] in [group] may be an Argo CD Application, whose delete can take what it
   * deployed with it. A null group (an event names no group) may be one until it is read.
   */
  fun argoApplication(kind: String, group: String?): Boolean = kind == "Application" && group in setOf(null, KnownVersions.ARGO)

  /**
   * Whether Argo CD deletes what the Application [app] deployed when it is deleted (its resources
   * finalizer, in the foreground or the background), and those resources by kind, from its status.
   */
  fun argoScope(app: JsonObject): Pair<Boolean, List<KindCount>> {
    val metadata = app["metadata"] as? JsonObject
    val finalizers = (metadata?.get("finalizers") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val cascade = finalizers.any { it == ARGO_FINALIZER || it.startsWith("$ARGO_FINALIZER/") }
    val resources = ((app["status"] as? JsonObject)?.get("resources") as? JsonArray).orEmpty().mapNotNull { r -> ((r as? JsonObject)?.get("kind") as? JsonPrimitive)?.contentOrNull }
    return cascade to resources.groupingBy { it }.eachCount().map { KindCount(it.key, it.value) }.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind })
  }

  /** The finalizer with which Argo CD deletes what an Application deployed before the Application goes. */
  const val ARGO_FINALIZER = "resources-finalizer.argocd.argoproj.io"

  /** The kinds a line names in full; the others are counted. */
  private const val NAMED_KINDS = 3

  /** The warning a delete sheet shows first, in the error color: Argo CD deletes what the app deployed with it. Null when it does not. */
  fun argoWarning(scope: DeleteScope): Txt? {
    val resources = scope.argoResources ?: return null
    if (!scope.argoCascade) return null
    return plural(R.plurals.delete_argo_cascade, resources.total, resources.total, kinds(resources))
  }

  /** "3 Deployment, 2 Service, 1 ConfigMap, 2 more kinds": the largest kinds named with their counts, the rest counted. */
  private fun kinds(counts: List<KindCount>): Txt {
    val named = counts.take(NAMED_KINDS).listed
    val more = counts.size - NAMED_KINDS
    return if (more > 0) plural(R.plurals.delete_argo_more_kinds, more, named, more) else raw(named)
  }

  /** Whether a pod asked to go at [deletionTimestamp] (the end of its grace period) is past it at [now]: what a force delete is for. */
  fun forceable(deletionTimestamp: String?, now: Instant): Boolean = deletionTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let(now::isAfter) == true

  /** Everything [uid] owns in [index], its children's children included, counted by kind, the largest count first. */
  fun owned(index: List<IndexedObject>, uid: String): List<KindCount> {
    if (uid.isEmpty()) return emptyList()
    val children = HashMap<String, MutableList<IndexedObject>>()
    index.forEach { o -> o.owners.forEach { children.getOrPut(it) { mutableListOf() } += o } }
    val seen = HashSet<String>()
    val found = mutableListOf<IndexedObject>()
    val next = ArrayDeque(listOf(uid))
    while (next.isNotEmpty()) children[next.removeFirst()]?.forEach { c -> if (c.uid.isNotEmpty() && seen.add(c.uid)) { found += c; next += c.uid } }
    return counts(found)
  }

  /** What [index] holds in the namespace [name], counted by kind. */
  fun held(index: List<IndexedObject>, name: String): List<KindCount> = counts(index.filter { it.namespace == name })

  /** The objects a list of a custom kind answered, the first [COUNT_LIMIT] at most: how many there are, and whether that is all of them. */
  fun customCount(list: JsonObject): Pair<Int, Boolean> {
    val items = (list["items"] as? JsonArray)?.size ?: 0
    val metadata = list["metadata"] as? JsonObject
    val remaining = (metadata?.get("remainingItemCount") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    val more = !(metadata?.get("continue") as? JsonPrimitive)?.contentOrNull.isNullOrEmpty()
    return when {
      remaining != null -> items + remaining to true
      else -> items to !more
    }
  }

  /** Where the objects of the kind a CustomResourceDefinition [crd] defines are listed: its group, its stored version and its plural. */
  fun customPath(crd: JsonObject): String? {
    val spec = crd["spec"] as? JsonObject ?: return null
    val group = (spec["group"] as? JsonPrimitive)?.contentOrNull ?: return null
    val plural = ((spec["names"] as? JsonObject)?.get("plural") as? JsonPrimitive)?.contentOrNull ?: return null
    val versions = (spec["versions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val version = (versions.firstOrNull { (it["storage"] as? JsonPrimitive)?.contentOrNull == "true" } ?: versions.firstOrNull())?.let { (it["name"] as? JsonPrimitive)?.contentOrNull } ?: return null
    return "/apis/$group/$version/$plural?limit=$COUNT_LIMIT"
  }

  /** The kind a CustomResourceDefinition [crd] defines. */
  fun customKind(crd: JsonObject): String? = (((crd["spec"] as? JsonObject)?.get("names") as? JsonObject)?.get("kind") as? JsonPrimitive)?.contentOrNull

  /** The lines the sheet says about what goes with a delete of [kind], the first one about what it owns or holds, left out when that was not counted ([DeleteScope.uncounted]). */
  fun summary(kind: String, group: String?, scope: DeleteScope): List<Txt> = buildList {
    val namespace = kind == "Namespace" && group.isNullOrEmpty()
    val crd = typed(kind, group) && !namespace
    when {
      !crd && scope.uncounted != null -> Unit
      namespace -> scope.held.orEmpty().let { held -> add(if (held.isEmpty()) txt(R.string.delete_namespace_empty) else plural(R.plurals.delete_namespace_holds, held.total, held.total, held.listed)) }
      crd -> scope.custom?.let { n ->
          val what = scope.customKind ?: kind
          add(
            when {
              !scope.customExact -> txt(R.string.delete_crd_objects_more, n, what)
              n == 0 -> txt(R.string.delete_crd_none, what)
              else -> plural(R.plurals.delete_crd_objects, n, n, what)
            }
          )
        }
      scope.owned.isNotEmpty() -> add(plural(R.plurals.delete_owned, scope.owned.total, scope.owned.total, scope.owned.listed))
      else -> add(txt(R.string.delete_owned_none))
    }
    // With the finalizer the sheet warns apart, in the error color; without it, what was deployed stays.
    scope.argoResources?.takeIf { !scope.argoCascade }?.let { resources ->
      add(if (resources.isEmpty()) txt(R.string.delete_argo_keeps_none) else plural(R.plurals.delete_argo_keeps, resources.total, resources.total, kinds(resources)))
    }
    scope.mountedBy?.takeIf { it.isNotEmpty() }?.let { add(plural(R.plurals.delete_claim_mounted, it.size, it.joinToString())) }
    scope.volume?.let { pv ->
      add(
        when (scope.reclaimPolicy) {
          "Delete" -> txt(R.string.delete_claim_volume_delete, pv)
          "Retain" -> txt(R.string.delete_claim_volume_retain, pv)
          null -> txt(R.string.delete_claim_volume_unknown, pv)
          else -> txt(R.string.delete_claim_volume_policy, pv, scope.reclaimPolicy)
        }
      )
    }
  }

  private fun counts(objects: List<IndexedObject>): List<KindCount> = objects.groupingBy { it.kind }.eachCount().map { KindCount(it.key, it.value) }.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind })

  private val List<KindCount>.total: Int
    get() = sumOf { it.count }

  /** "2 Pod, 1 ReplicaSet": kinds as the cluster names them, with their counts. */
  private val List<KindCount>.listed: String
    get() = joinToString { "${it.count} ${it.kind}" }
}
