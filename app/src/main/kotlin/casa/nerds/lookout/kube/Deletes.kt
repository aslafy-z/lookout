package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.Txt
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
 * deletes them with it ([argoCascade]: its resources finalizer is set). An ApplicationSet has the
 * number of its apps ([argoApps], null when they could not be read), what goes with those that
 * have the finalizer ([argoResources]) and what the others leave ([argoKept]).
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
  val argoApps: Int? = null,
  val argoKept: List<KindCount> = emptyList(),
  /** The kinds the index lacks because the credentials may not list them: not counted in [owned] or [held]. */
  val unlisted: List<String> = emptyList(),
  /** The kinds the index lacks because their read failed (a timeout, a 5xx): not counted either. */
  val unread: List<String> = emptyList(),
  /** Why nothing was counted: a list the index is made of was never read. [owned] and [held] then say nothing. */
  val uncounted: ReadFailure? = null,
)

/** What becomes of the things around a deleted object, in the order its sheet lists them. */
enum class Fate(@StringRes val title: Int) {
  DELETED(R.string.delete_fate_deleted),
  STAYS(R.string.delete_fate_stays),
  POLICY(R.string.delete_fate_policy),
  HOLDS(R.string.delete_fate_holds),
  NOT_COUNTED(R.string.delete_fate_not_counted),
}

/** One thing around a deleted object: [name] (a kind, `pod/db-0`), and what is said of it (how many, its policy), if anything. */
data class FateRow(val name: Txt, val value: Txt? = null)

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

  /** Whether [kind] in [group] is an Argo CD ApplicationSet: it owns the Applications it made, which go with it. */
  fun argoSet(kind: String, group: String?): Boolean = kind == "ApplicationSet" && group in setOf(null, KnownVersions.ARGO)

  /** Where the Applications an ApplicationSet at [path] made are listed: they are in its namespace. */
  fun argoSetApps(path: String): String? =
    path.takeIf { it.startsWith("/apis/${KnownVersions.ARGO}/") && "/applicationsets/" in it }?.let { it.substringBeforeLast("/applicationsets/") + "/applications" }

  /** What goes with the ApplicationSet of [uid], of the Applications in [list]: each app it owns goes, with what it deployed when it has the finalizer. */
  fun argoSetScope(list: JsonObject, uid: String): DeleteScope {
    val apps =
      (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { app ->
        ((app["metadata"] as? JsonObject)?.get("ownerReferences") as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("uid") as? JsonPrimitive)?.contentOrNull == uid }
      }
    val (cascading, keeping) = apps.map(::argoScope).partition { it.first }
    return DeleteScope(argoResources = summed(cascading.flatMap { it.second }), argoCascade = cascading.isNotEmpty(), argoApps = apps.size, argoKept = summed(keeping.flatMap { it.second }))
  }

  private fun summed(counts: List<KindCount>): List<KindCount> =
    counts.groupingBy { it.kind }.fold(0) { n, c -> n + c.count }.map { KindCount(it.key, it.value) }.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind })

  /**
   * Whether the name is typed because Argo CD may delete what was deployed with the object: until
   * [scope] is read, and past it unless it says that nothing deployed goes.
   */
  fun argoTyped(kind: String, group: String?, scope: DeleteScope?): Boolean =
    when {
      argoApplication(kind, group) -> scope == null || (scope.argoResources != null && scope.argoCascade)
      argoSet(kind, group) -> scope?.argoApps == null || scope.argoCascade
      else -> false
    }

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

  /** Whether the sheet warns first, in the error color, that Argo CD deletes what the app, or the apps of a set, deployed with it. */
  fun argoWarns(scope: DeleteScope): Boolean = scope.argoCascade && !scope.argoResources.isNullOrEmpty()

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

  /**
   * What a delete of [kind] does to the things around the object, by [Fate]. [Fate.DELETED] with
   * no row says that nothing counted goes with it; it is left out when that was not counted
   * ([DeleteScope.uncounted]). A CRD's objects are counted by listing them, what a namespace
   * holds and what an object owns from the index of Search, which has gaps ([Fate.NOT_COUNTED]).
   */
  fun fates(kind: String, group: String?, scope: DeleteScope): Map<Fate, List<FateRow>> {
    val namespace = kind == "Namespace" && group.isNullOrEmpty()
    val crd = typed(kind, group) && !namespace
    val argo = scope.argoResources.orEmpty()
    val volume = scope.volume?.let { FateRow(raw("pv/$it"), scope.reclaimPolicy?.let { p -> raw("reclaimPolicy: $p") } ?: txt(R.string.delete_policy_unread)) }
    val counted = crd || scope.uncounted == null
    val deleted = buildList {
      if (crd) scope.custom?.takeIf { it > 0 }?.let { n -> add(FateRow(raw(scope.customKind ?: kind), raw(if (scope.customExact) "$n" else "> $n"))) }
      else if (counted) addAll(rows(if (namespace) scope.held.orEmpty() else scope.owned))
      scope.argoApps?.takeIf { it > 0 }?.let { add(FateRow(raw("Application"), raw("$it"))) }
      if (scope.argoCascade) addAll(rows(argo))
      if (scope.reclaimPolicy == "Delete") volume?.let(::add)
    }
    return buildMap {
      if (deleted.isNotEmpty() || (counted && (!crd || scope.custom != null))) put(Fate.DELETED, deleted)
      val stays = buildList {
        if (!scope.argoCascade) addAll(rows(argo))
        addAll(rows(scope.argoKept))
        if (scope.reclaimPolicy == "Retain") volume?.let(::add)
      }
      if (stays.isNotEmpty()) put(Fate.STAYS, stays)
      if (scope.reclaimPolicy !in setOf("Delete", "Retain")) volume?.let { put(Fate.POLICY, listOf(it)) }
      scope.mountedBy?.takeIf { it.isNotEmpty() }?.let { pods -> put(Fate.HOLDS, pods.map { FateRow(raw("pod/$it")) }) }
      if (!crd && counted) {
        val apps = if (argoSet(kind, group) && scope.argoApps == null) listOf(FateRow(raw("Application"), txt(R.string.delete_gap_unread))) else emptyList()
        val gaps = apps + scope.unlisted.map { FateRow(raw(it), txt(R.string.delete_gap_denied)) } + scope.unread.map { FateRow(raw(it), txt(R.string.delete_gap_unread)) }
        put(Fate.NOT_COUNTED, gaps + FateRow(txt(R.string.delete_gap_custom), txt(R.string.delete_gap_index)))
      }
    }
  }

  private fun rows(counts: List<KindCount>): List<FateRow> = counts.map { FateRow(raw(it.kind), raw("${it.count}")) }

  private fun counts(objects: List<IndexedObject>): List<KindCount> = objects.groupingBy { it.kind }.eachCount().map { KindCount(it.key, it.value) }.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind })
}
