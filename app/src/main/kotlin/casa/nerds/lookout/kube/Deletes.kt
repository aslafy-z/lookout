package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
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
 * it owns, or those of a CustomResourceDefinition's kind do, at any depth, among the kinds Search indexes; [held] what a Namespace holds, among the
 * same kinds; [custom] the objects of the kind a CustomResourceDefinition defines, [customExact]
 * false when there are more than were counted. A claim has the pods that still mount it
 * ([mountedBy]), or without any the workloads that still name it ([namedBy]), and the volume it is bound to with its reclaim policy.
 * A ConfigMap or a Secret, of [namespace], has in [namedBy] all that reads or names it. [module]
 * is what an integration says goes with an object of its own, or with those that a Namespace or a
 * CustomResourceDefinition takes.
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
  /** Why the claim itself could not be read: neither its volume, nor what becomes of its data, nor the pods that mount it are known. */
  val claimUnread: ReadFailure? = null,
  val namespace: String? = null,
  val namedBy: List<Ref> = emptyList(),
  /** The kinds that may name it too and could not be read. */
  val namedUnread: List<String> = emptyList(),
  /** What made a claim no pod mounts and may start again with it, as `kind/name`. */
  val owners: List<String> = emptyList(),
  val volume: String? = null,
  val reclaimPolicy: String? = null,
  val module: ModuleDelete? = null,
  /** What becomes of the volumes of the claims that go with it; null when none goes. */
  val volumes: VolumesGone? = null,
  /** How many claims a StatefulSet leaves behind. */
  val left: Int = 0,
  /** The kinds the index lacks because the credentials may not list them: not counted in [owned] or [held]. */
  val unlisted: List<String> = emptyList(),
  /** The kinds the index lacks because their read failed (a timeout, a 5xx): not counted either. */
  val unread: List<String> = emptyList(),
  /** Why nothing was counted: a list the index is made of was never read. [owned] and [held] then say nothing. */
  val uncounted: ReadFailure? = null,
)

/**
 * The volumes of the claims a delete takes: those [lost] with their data, and those [kept] by
 * their reclaim policy. [unread] when their policies could not be read.
 */
data class VolumesGone(val lost: Int = 0, val kept: Int = 0, val unread: Boolean = false)

/**
 * What an integration says of the delete of one of its objects, beyond what Kubernetes does, and
 * what is said of a volume snapshot, whose data the snapshot controller deletes or keeps:
 * [goes] with it and [stays], by kind, and the kinds it could not count ([unread]). [warning] is
 * told first, in the error color, [note] under the counts, and [effect] in place of the line that
 * says what a delete does. [typed] asks for the name to be typed.
 */
data class ModuleDelete(
  val goes: List<KindCount> = emptyList(),
  val stays: List<KindCount> = emptyList(),
  val unread: List<String> = emptyList(),
  val warning: Txt? = null,
  val note: Txt? = null,
  @StringRes val effect: Int? = null,
  val typed: Boolean = false,
) {
  /** This and what [other] says of the same delete. */
  operator fun plus(other: ModuleDelete): ModuleDelete =
    ModuleDelete(
      goes + other.goes,
      stays + other.stays,
      (unread + other.unread).distinct(),
      joined("\n", warning, other.warning),
      joined("\n", note, other.note),
      effect ?: other.effect,
      typed || other.typed,
    )
}

/** What follows the delete of a pod; [effect] is the line of its sheet that says so. */
enum class PodAfter(@StringRes val effect: Int) {
  /** Its controller makes another. */
  REPLACED(R.string.write_delete_pod_effect),
  /** Its Job counts it as a failed try, and makes another while it has tries left. */
  TRY(R.string.write_delete_pod_effect_try),
  /** Nothing owns it. */
  BARE(R.string.write_delete_pod_effect_bare),
  /** A static pod, owned by its Node: the kubelet runs it from a file, and puts its entry back in the API. */
  STATIC(R.string.write_delete_pod_effect_static),
  /** Its containers are done, as those of an evicted pod: the pod in its place, if one is due, is there already. */
  ENDED(R.string.write_delete_pod_effect_ended);

  companion object {
    fun of(pod: KubePod): PodAfter =
      when {
        pod.metadata.ownerReferences.any { it.kind == "Node" } -> STATIC
        pod.status.phase == "Succeeded" || pod.status.phase == "Failed" -> ENDED
        pod.metadata.ownerReferences.isEmpty() -> BARE
        // The label tells a Job of Kubernetes from the kinds of others named Job.
        pod.metadata.ownerReferences.any { it.kind == "Job" } && JOB_NAME in pod.metadata.labels -> TRY
        else -> REPLACED
      }

    /** The label the Job controller gives its pods. */
    private const val JOB_NAME = "job-name"
  }
}

/** What becomes of the things around a deleted object, in the order its sheet lists them. */
enum class Fate(@StringRes val title: Int) {
  DELETED(R.string.delete_fate_deleted),
  STAYS(R.string.delete_fate_stays),
  POLICY(R.string.delete_fate_policy),
  HOLDS(R.string.delete_fate_holds),
  NAMED(R.string.delete_fate_named),
  NOT_COUNTED(R.string.delete_fate_not_counted),
}

/** One thing around a deleted object: [name] (a kind, `pod/db-0`), and what is said of it (how many, its policy), if anything. */
data class FateRow(val name: Txt, val value: Txt? = null)

/** The requests and the words of a delete of any kind. */
object Deletes {

  /** The custom resources counted for the sheet of a CustomResourceDefinition; past it the sheet says "more than". */
  const val COUNT_LIMIT = 500

  const val CRD_GROUP = "apiextensions.k8s.io"

  private const val CLAIM = "PersistentVolumeClaim"
  private const val VOLUME = "PersistentVolume"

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
   * Whether the sheet of this kind waits for what goes with the object before it can be confirmed:
   * a volume lost with its claim, or keys others are sealed with, are told by that read alone. A
   * pod is not worth the wait: its sheet says from the start what follows.
   */
  fun awaited(kind: String, group: String?): Boolean = !(kind == "Pod" && group.isNullOrEmpty())

  /** Whether a pod asked to go at [deletionTimestamp] (the end of its grace period) is past it at [now]: what a force delete is for. */
  fun forceable(deletionTimestamp: String?, now: Instant): Boolean = deletionTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let(now::isAfter) == true

  /** Everything the objects of [uids] own in [index], their children's children included and themselves left out, counted by kind, the largest count first. */
  fun owned(index: List<IndexedObject>, uids: Set<String>): List<KindCount> = counts(ownedBy(index, uids))

  private fun ownedBy(index: List<IndexedObject>, uids: Set<String>): List<IndexedObject> {
    val roots = uids - ""
    if (roots.isEmpty()) return emptyList()
    val children = HashMap<String, MutableList<IndexedObject>>()
    index.forEach { o -> o.owners.forEach { children.getOrPut(it) { mutableListOf() } += o } }
    val seen = HashSet(roots)
    val found = mutableListOf<IndexedObject>()
    val next = ArrayDeque(roots)
    while (next.isNotEmpty()) children[next.removeFirst()]?.forEach { c -> if (c.uid.isNotEmpty() && seen.add(c.uid)) { found += c; next += c.uid } }
    return found
  }

  /** The claims of [index], each as its namespace and its name, that go with the objects of [uids], or with the namespace [held]. */
  fun claims(index: List<IndexedObject>, uids: Set<String>, held: String? = null): Set<Pair<String, String>> =
    (if (held != null) index.filter { it.namespace == held } else ownedBy(index, uids)).filter { it.kind == CLAIM && it.group.isNullOrEmpty() }.mapTo(HashSet()) { it.namespace.orEmpty() to it.name }

  /** What becomes of the volumes of [claims], by the list of volumes [volumes]; null when no claim has one. */
  fun volumes(volumes: JsonObject, claims: Set<Pair<String, String>>): VolumesGone? {
    val policies = volumes.list("items").mapNotNull { it as? JsonObject }.filter { PersistentVolumes.claimOf(it) in claims }.map { it.text("spec", "persistentVolumeReclaimPolicy") }
    val kept = policies.count { it == "Retain" }
    return VolumesGone(lost = policies.size - kept, kept = kept).takeIf { policies.isNotEmpty() }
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
    val volume = scope.volume?.let { FateRow(raw("pv/$it"), scope.reclaimPolicy?.let { p -> raw("reclaimPolicy: $p") } ?: txt(R.string.delete_policy_unread)) }
    val counted = crd || scope.uncounted == null
    val deleted = buildList {
      if (crd) scope.custom?.takeIf { it > 0 }?.let { n -> add(FateRow(raw(scope.customKind ?: kind), raw(if (scope.customExact) "$n" else "> $n"))) }
      if (counted) addAll(rows(if (namespace) scope.held.orEmpty() else scope.owned))
      addAll(rows(scope.module?.goes.orEmpty()))
      if (scope.reclaimPolicy == "Delete") volume?.let(::add)
      addAll(rows(listOf(KindCount(VOLUME, scope.volumes?.lost ?: 0)).filter { it.count > 0 }))
    }
    return buildMap {
      if (deleted.isNotEmpty() || (counted && scope.claimUnread == null && (!crd || scope.custom != null))) put(Fate.DELETED, deleted)
      val stays = buildList {
        addAll(rows(scope.module?.stays.orEmpty()))
        if (scope.reclaimPolicy == "Retain") volume?.let(::add)
        addAll(rows(listOf(KindCount(CLAIM, scope.left), KindCount(VOLUME, scope.volumes?.kept ?: 0)).filter { it.count > 0 }))
      }
      if (stays.isNotEmpty()) put(Fate.STAYS, stays)
      if (scope.reclaimPolicy !in setOf("Delete", "Retain")) volume?.let { put(Fate.POLICY, listOf(it)) }
      if (scope.volumes?.unread == true) put(Fate.POLICY, listOf(FateRow(raw(VOLUME), txt(R.string.delete_policy_unread))))
      scope.mountedBy?.takeIf { it.isNotEmpty() }?.let { pods -> put(Fate.HOLDS, pods.map { FateRow(raw("pod/$it")) }) }
      val named = scope.owners.map { FateRow(raw(it), txt(R.string.delete_named_owner)) } + scope.namedBy.filter { spelled(it) !in scope.owners }.map { FateRow(raw(spelled(it)), it.namespace?.takeIf { from -> scope.namespace != null && from != scope.namespace }?.let { from -> raw("namespace: $from") }) }
      if (named.isNotEmpty()) put(Fate.NAMED, named)
      val gaps = buildList {
        if (scope.namedUnread.isNotEmpty()) add(FateRow(raw(scope.namedUnread.joinToString()), txt(R.string.delete_gap_users)))
        if (counted && (!crd || (scope.custom ?: 0) > 0)) {
          scope.unlisted.forEach { add(FateRow(raw(it), txt(R.string.delete_gap_denied))) }
          (scope.module?.unread.orEmpty() + scope.unread).forEach { add(FateRow(raw(it), txt(R.string.delete_gap_unread))) }
          if (!crd) add(FateRow(txt(R.string.delete_gap_custom), txt(R.string.delete_gap_index)))
        }
      }
      if (gaps.isNotEmpty()) put(Fate.NOT_COUNTED, gaps)
    }
  }

  private fun spelled(ref: Ref): String = "${ref.kind.lowercase()}/${ref.name}"

  private fun rows(counts: List<KindCount>): List<FateRow> = counts.map { FateRow(raw(it.kind), raw("${it.count}")) }

  private fun counts(objects: List<IndexedObject>): List<KindCount> = objects.groupingBy { it.kind }.eachCount().map { KindCount(it.key, it.value) }.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind })
}
