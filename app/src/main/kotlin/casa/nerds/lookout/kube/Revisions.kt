package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** The revision a workload is at: its [number], when it [came] and the program it came [by], each when that is known. */
data class CurrentRevision(val number: Long, val came: Instant?, val by: String? = null)

/**
 * The revisions of a workload that rolls out, as the objects that keep them tell: ReplicaSets
 * for a Deployment, ControllerRevisions for a StatefulSet or a DaemonSet.
 */
object Revisions {

  /** Those of [holders] that [workload] of [kind] owns, each under the number of its revision. */
  fun owned(kind: String, workload: JsonObject, holders: List<JsonObject>): List<Pair<Long, JsonObject>> {
    val uid = workload.text("metadata", "uid") ?: return emptyList()
    return holders
      .filter { h -> (h.at("metadata", "ownerReferences") as? JsonArray).orEmpty().any { it.text("uid") == uid } }
      .mapNotNull { h -> (if (kind == DEPLOYMENT) WorkloadWrites.revision(h) else h.text("revision")?.toLongOrNull())?.let { it to h } }
  }

  /** The number of the revision [workload] is at: a Deployment names it, the others are at the highest of theirs in [owned], the one their controller numbered last. */
  fun number(kind: String, workload: JsonObject, owned: List<Pair<Long, JsonObject>>): Long? = if (kind == DEPLOYMENT) WorkloadWrites.revision(workload) else owned.maxOfOrNull { it.first }

  /** The revision [workload] of [kind] is at, from the [holders] of its namespace; null when it cannot be told. */
  fun current(kind: String, workload: JsonObject, holders: List<JsonObject>): CurrentRevision? {
    val owned = owned(kind, workload, holders)
    val number = number(kind, workload, owned) ?: return null
    val holder = owned.firstOrNull { it.first == number }?.second
    val made = holder?.let { made(number, it, owned) }
    return CurrentRevision(number, made ?: settled(workload), made?.let { ManagedFields.writer(workload.at("metadata", "managedFields"), it, "spec", "template") })
  }

  /**
   * When [revision] came: as its [holder] was made, unless a roll back took an older one again,
   * which gets the new number and keeps its date. A ReplicaSet lists the numbers it had; a
   * ControllerRevision does not, but one with a lower number was then made after it.
   */
  fun made(revision: Long, holder: JsonObject, owned: List<Pair<Long, JsonObject>>): Instant? {
    val at = instant(holder.text("metadata", "creationTimestamp")) ?: return null
    val again = !holder.text("metadata", "annotations", HAD).isNullOrEmpty() || owned.any { (number, h) -> number < revision && instant(h.text("metadata", "creationTimestamp"))?.isAfter(at) == true }
    return at.takeUnless { again }
  }

  /**
   * What the revision [workload] is at changed of the one before it, in the names of [changes], an image with
   * what it was and what it is. Empty when nothing differs; null when either is not kept.
   */
  fun brought(kind: String, workload: JsonObject, holders: List<JsonObject>): List<String>? {
    val owned = owned(kind, workload, holders)
    val number = number(kind, workload, owned) ?: return null
    val now = owned.firstOrNull { it.first == number }?.second ?: return null
    val before = owned.filter { it.first < number }.maxByOrNull { it.first }?.second ?: return null
    return changes(template(kind, before), template(kind, now), ::moved)
  }

  /** For how long a page says what its latest revision changed, when that one went well. */
  val NEW_FOR: Duration = Duration.ofDays(1)

  /** The first of the names in [changes], as [brought] gives them, and how many more there are. */
  fun told(changes: List<String>): Txt =
    (changes.take(TOLD).map(::raw) + listOfNotNull((changes.size - TOLD).takeIf { it > 0 }?.let { txt(R.string.events_more, it) })).joined(" · ")

  /** The pod template that [holder], an object that keeps a revision of a workload of [kind], has. */
  fun template(kind: String, holder: JsonObject): JsonElement? = if (kind == DEPLOYMENT) holder.at("spec", "template") else holder.at("data", "spec", "template")

  /** The change of an image [from] one [to] another: their tags, or their digests under one tag; whole when it is another image. */
  private fun moved(from: String, to: String): String {
    val (a, b) = ImageRef.parse(from) to ImageRef.parse(to)
    return when {
      a.name != b.name -> IMAGE + " " + KindPages.shortImage(from) + ARROW + KindPages.shortImage(to)
      a.tag != b.tag -> IMAGE + " " + (a.tag ?: LATEST) + ARROW + (b.tag ?: LATEST)
      a.digest != null && b.digest != null -> IMAGE + " @" + short(a.digest) + ARROW + "@" + short(b.digest)
      else -> IMAGE
    }
  }

  private fun short(digest: String): String = digest.substringAfter(':').take(12)

  /** When the last rollout of a Deployment ended, which its condition keeps until the next one. */
  private fun settled(workload: JsonObject): Instant? =
    (workload.at("status", "conditions") as? JsonArray).orEmpty().firstOrNull { it.text("type") == "Progressing" && it.text("reason") == "NewReplicaSetAvailable" }?.let { instant(it.text("lastUpdateTime")) }

  /**
   * What the pod template [then] of an earlier revision has that differs from [now], the one that
   * runs: the fields as a manifest names them, with the name of the variable, the volume, the
   * label or the annotation, and that of the container when there are several. Never a value,
   * which may be a secret; [image] words the change of an image. Empty when nothing differs, null
   * without a template.
   */
  fun changes(now: JsonElement?, then: JsonElement?, image: (String, String) -> String = { _, _ -> IMAGE }): List<String>? {
    val a = bare(now ?: return null) as? JsonObject ?: return null
    val b = bare(then ?: return null) as? JsonObject ?: return null
    return (containers(a, b, image) + podFields(a, b) + metadata(a, b)).distinct()
  }

  /** The images of the pod template [now] that [then] has another of, each with what it is and what it was, in the names of [changes]. */
  fun moves(now: JsonElement?, then: JsonElement?): List<String> = changes(now, then, ::moved).orEmpty().filter { ARROW in it }

  private fun containers(a: JsonObject, b: JsonObject, image: (String, String) -> String): List<String> {
    fun of(template: JsonObject) = CONTAINERS.flatMap { (template.at("spec", it) as? JsonArray).orEmpty() }.mapNotNull { c -> (c as? JsonObject)?.let { it.text("name").orEmpty() to it } }.toMap()
    val (now, then) = of(a) to of(b)
    val several = maxOf(now.size, then.size) > 1
    return (now.keys + then.keys).flatMap { name ->
      val x = now[name]
      val y = then[name]
      if (x == null || y == null) listOf("container $name") else fields(x, y, image).map { if (several) "$name $it" else it }
    }
  }

  /** The fields in which the containers [a] and [b] differ. */
  private fun fields(a: JsonObject, b: JsonObject, image: (String, String) -> String): List<String> =
    differing(a, b).sortedBy { FIRST.indexOf(it).takeIf { i -> i >= 0 } ?: FIRST.size }.flatMap { field ->
      when (field) {
        IMAGE -> listOf(image(a.text(field).orEmpty(), b.text(field).orEmpty()))
        "env" -> named(a[field], b[field]).map { "env $it" }.ifEmpty { listOf(field) }
        "resources" -> differing(a[field] as? JsonObject, b[field] as? JsonObject)
        else -> listOf(field)
      }
    }

  private fun podFields(a: JsonObject, b: JsonObject): List<String> {
    val x = a["spec"] as? JsonObject
    val y = b["spec"] as? JsonObject
    // The old name of serviceAccountName, which the API server keeps the same.
    return (differing(x, y) - CONTAINERS - "serviceAccount").flatMap { field ->
      if (field == "volumes") named(x?.get(field), y?.get(field)).map { "volume $it" }.ifEmpty { listOf(field) } else listOf(field)
    }
  }

  private fun metadata(a: JsonObject, b: JsonObject): List<String> {
    fun of(part: String) = differing(a.at("metadata", part) as? JsonObject, b.at("metadata", part) as? JsonObject)
    return (of("labels") - WorkloadWrites.HASH).map { "label $it" } + of("annotations").map { if (it == RESTARTED) "restartedAt" else "annotation $it" }
  }

  private fun differing(a: JsonObject?, b: JsonObject?): List<String> = (a.orEmpty().keys + b.orEmpty().keys).filter { a?.get(it) != b?.get(it) }

  /** The names under which the lists [a] and [b] hold something else. */
  private fun named(a: JsonElement?, b: JsonElement?): List<String> {
    fun of(list: JsonElement?) = (list as? JsonArray).orEmpty().associateBy { it.text("name").orEmpty() }
    val (x, y) = of(a) to of(b)
    return (x.keys + y.keys).filter { x[it] != y[it] }
  }

  /** [e] without its nulls, which say the same as a field left out. An empty object may not: a selector `{}` picks everything. */
  private fun bare(e: JsonElement): JsonElement =
    when (e) {
      is JsonObject -> JsonObject(e.filterValues { it !is JsonNull }.mapValues { bare(it.value) })
      is JsonArray -> JsonArray(e.map(::bare))
      else -> e
    }

  private const val TOLD = 4

  /** The annotation a change was given its cause in, which the holder of its revision keeps. */
  const val CAUSE = "kubernetes.io/change-cause"
  private const val HAD = "deployment.kubernetes.io/revision-history"
  private const val RESTARTED = "kubectl.kubernetes.io/restartedAt"
  private const val DEPLOYMENT = "Deployment"
  private val CONTAINERS = setOf("initContainers", "containers")
  private const val IMAGE = "image"
  private const val ARROW = " → "

  /** The tag of an image whose reference names none. */
  private const val LATEST = "latest"
  private val FIRST = listOf(IMAGE, "env", "envFrom", "resources")
}
