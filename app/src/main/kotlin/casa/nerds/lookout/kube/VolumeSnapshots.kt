package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The pages of a VolumeSnapshot and of the VolumeSnapshotContent that holds it. */
object VolumeSnapshots {
  const val GROUP = "snapshot.storage.k8s.io"

  private const val CONTENT = "VolumeSnapshotContent"

  /** The annotation of a content whose VolumeSnapshot is being deleted, or was. */
  private const val MARKED = "snapshot.storage.kubernetes.io/volumesnapshot-being-deleted"

  /**
   * Whether [obj] can be used, as the kinds of the snapshot controller tell it: `readyToUse`, and
   * the last error of the driver, which is tried again and can stay on a snapshot that is ready.
   * Null when its status says neither.
   */
  fun state(obj: JsonObject): ObjectState? {
    val ready = obj.text("status", "readyToUse")
    val error = obj.text("status", "error", "message")?.ifEmpty { null }
    return when {
      ready == "true" -> ObjectState(txt(R.string.state_ready), null, null)
      error != null -> ObjectState(txt(R.string.state_not_ready), raw(error), PageHealth.FAIL)
      ready != null -> ObjectState(txt(R.string.state_not_ready), null, PageHealth.PENDING)
      else -> null
    }
  }

  /** A VolumeSnapshot: its size, when it was taken, and what it was taken from. */
  fun snapshot(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val taken = obj.text("status", "creationTime")?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val content = obj.text("status", "boundVolumeSnapshotContentName") ?: obj.text("spec", "source", "volumeSnapshotContentName")
    return page(
      obj,
      size = obj.text("status", "restoreSize"),
      rows = listOfNotNull(taken?.let { row(R.string.label_taken, ObjectFacts.ago(it, now)) }),
      links =
        listOfNotNull(
          obj.text("spec", "source", "persistentVolumeClaimName")?.let { txt(R.string.link_claim) to Ref("PersistentVolumeClaim", obj.text("metadata", "namespace"), it) },
          content?.let { txt(R.string.link_content) to Ref("VolumeSnapshotContent", null, it, GROUP) },
        ),
    )
  }

  /** A new claim filled from [snapshot], once it can be used: as the claim it was taken [from], under its name when that one is gone. */
  fun claim(snapshot: JsonObject, from: SavedFrom): Drafted? {
    if (snapshot.text("status", "readyToUse") != "true") return null
    val namespace = snapshot.text("metadata", "namespace") ?: return null
    val name = snapshot.text("metadata", "name") ?: return null
    val old = snapshot.text("spec", "source", "persistentVolumeClaimName")
    val spec = from.obj?.at("spec")
    val made = old?.takeIf { from.gone } ?: "${old ?: name}-restored"
    // A driver may tell a restore size of 0; a claim smaller than its snapshot is refused.
    val size =
      listOfNotNull(snapshot.text("status", "restoreSize"), spec.text("resources", "requests", "storage")).maxByOrNull { ContainerResources.quantity(it) ?: 0.0 }?.takeIf { (ContainerResources.quantity(it) ?: 0.0) > 0.0 }
    val claim = buildJsonObject {
      put("apiVersion", "v1")
      put("kind", "PersistentVolumeClaim")
      putJsonObject("metadata") {
        put("name", made)
        put("namespace", namespace)
      }
      putJsonObject("spec") {
        put("accessModes", spec.at("accessModes") ?: JsonArray(listOf(JsonPrimitive("ReadWriteOnce"))))
        spec.text("storageClassName")?.let { put("storageClassName", it) }
        spec.text("volumeMode")?.let { put("volumeMode", it) }
        putJsonObject("resources") { putJsonObject("requests") { put("storage", size.orEmpty()) } }
        putJsonObject("dataSource") {
          put("apiGroup", GROUP)
          put("kind", "VolumeSnapshot")
          put("name", name)
        }
      }
    }
    val fill = listOfNotNull(if (spec == null) txt(R.string.snapshot_claim_class) else null, if (size == null) txt(R.string.snapshot_claim_size) else null)
    return Drafted(txt(R.string.snapshot_claim), claim, listOf(if (made == old) txt(R.string.snapshot_claim_back, made) else txt(R.string.snapshot_claim_unused, made)), fill)
  }

  /** The page of the VolumeSnapshot [obj], with the claim that can be made from it, filled as the one it was taken from is now. */
  suspend fun read(client: KubeClient, obj: JsonObject): KindPage {
    if (obj.text("status", "readyToUse") != "true") return snapshot(obj)
    val claim = obj.text("spec", "source", "persistentVolumeClaimName")
    val from = if (claim == null) SavedFrom(null) else SavedFrom.read(client, "/api/v1/namespaces/${obj.text("metadata", "namespace")}/persistentvolumeclaims/$claim")
    return snapshot(obj).copy(next = claim(obj, from))
  }

  /** A VolumeSnapshotContent: where the data is, and what becomes of it when its VolumeSnapshot is deleted. */
  fun content(obj: JsonObject): KindPage {
    val name = obj.text("spec", "volumeSnapshotRef", "name")
    return page(
      obj,
      // A number of bytes here, a quantity on the VolumeSnapshot.
      size = obj.text("status", "restoreSize")?.let(KindPages::bytes),
      rows =
        listOfNotNull(
          obj.text("spec", "deletionPolicy")?.let { row(R.string.label_deletion_policy, deletion(it)) },
          obj.text("spec", "driver")?.let { row(R.string.label_driver, it) },
          obj.text("status", "snapshotHandle")?.let { row(R.string.label_snapshot_handle, it) },
        ),
      links = listOfNotNull(name?.let { txt(R.string.link_snapshot) to Ref("VolumeSnapshot", obj.text("spec", "volumeSnapshotRef", "namespace"), it, GROUP) }),
    )
  }

  /** Whether a delete of [kind] of [group] decides of the data of a snapshot. */
  fun deletes(kind: String, group: String?): Boolean = group == GROUP && (kind == "VolumeSnapshot" || kind == CONTENT)

  /** What a delete of the object of [kind] at [path] does to the data it stands for, both read as they are now; null when it leaves it alone. */
  suspend fun deleted(client: KubeClient, kind: String, path: String): ModuleDelete? =
    try {
      val obj = client.raw(path)
      if (kind == CONTENT) goes(obj) { isGone(client, obj, path) } else contentOf(client, obj, path)?.let { goes(obj, it) }
    } catch (_: IOException) {
      ModuleDelete(note = txt(R.string.snapshot_delete_unread))
    }

  /**
   * The content of the snapshot [obj] at [path]; null when it has none, or one that is gone. The
   * content of one just taken from a claim is there, under a fixed name, before the snapshot names it.
   */
  private suspend fun contentOf(client: KubeClient, obj: JsonObject, path: String): JsonObject? {
    val made = if (obj.at("spec", "source", "persistentVolumeClaimName") == null) null else obj.text("metadata", "uid")?.let { "snapcontent-$it" }
    val name = obj.text("status", "boundVolumeSnapshotContentName")?.ifEmpty { null } ?: made ?: return null
    return there(client, "${path.substringBefore("/namespaces/")}/volumesnapshotcontents/${ApiPath.segment(name)}")
  }

  /** Whether the VolumeSnapshot the content [obj] at [path] is bound to is gone, one made since under its name included. One that cannot be read is not. */
  private suspend fun isGone(client: KubeClient, obj: JsonObject, path: String): Boolean {
    val ref = obj.at("spec", "volumeSnapshotRef")
    val snapshot = "${path.substringBefore("/volumesnapshotcontents/")}/namespaces/${ApiPath.segment(ref.text("namespace").orEmpty())}/volumesnapshots/${ApiPath.segment(ref.text("name").orEmpty())}"
    return try {
      there(client, snapshot)?.text("metadata", "uid") != ref.text("uid")
    } catch (_: IOException) {
      false
    }
  }

  /** The object at [path], null when there is none. */
  private suspend fun there(client: KubeClient, path: String): JsonObject? =
    try {
      client.raw(path)
    } catch (e: KubeApiException) {
      if (e.code == 404) null else throw e
    }

  /** How many of [snapshots] take their data with them, by the contents of the cluster, read at once. */
  suspend fun losing(client: KubeClient, snapshots: List<JsonObject>): Int {
    val api = snapshots.firstNotNullOfOrNull { it.text("apiVersion") } ?: return snapshots.size
    val lost = client.raw("/apis/$api/volumesnapshotcontents").list("items").filter { it.text("spec", "deletionPolicy") == "Delete" }.mapNotNull { it.text("spec", "volumeSnapshotRef", "uid")?.ifEmpty { null } }.toSet()
    return snapshots.count { it.text("metadata", "uid") in lost }
  }

  /**
   * What a delete of [snapshot] does to its data, by the deletion policy of [content]; null when
   * the two do not name each other: the snapshot controller then leaves the content as it is. It
   * holds back a member of a group snapshot until the group is deleted.
   */
  fun goes(snapshot: JsonObject, content: JsonObject): ModuleDelete? {
    val ref = content.at("spec", "volumeSnapshotRef")
    if (listOf("name", "namespace", "uid").any { ref.text(it) != snapshot.text("metadata", it) }) return null
    snapshot.text("status", "volumeGroupSnapshotName")?.let { return ModuleDelete(note = txt(R.string.snapshot_delete_group, it)) }
    val one = listOf(KindCount(CONTENT, 1))
    return if (deletesData(content)) ModuleDelete(goes = one, warning = txt(R.string.snapshot_delete_lost)) else ModuleDelete(stays = one, note = txt(R.string.snapshot_delete_kept))
  }

  /**
   * What a delete of the VolumeSnapshotContent [content] by itself does to the data it leads to. One
   * bound to a VolumeSnapshot is held until the delete of that one has marked it, whatever its
   * policy: never, once that one [isGone]. One given by hand and not bound yet is not held.
   */
  suspend fun goes(content: JsonObject, isGone: suspend () -> Boolean): ModuleDelete {
    val ref = content.at("spec", "volumeSnapshotRef")
    val free = ref.text("uid").isNullOrEmpty() && content.at("spec", "source", "snapshotHandle") != null
    return when {
      !free && content.at("metadata", "annotations", MARKED) == null ->
        ModuleDelete(note = txt(if (isGone()) R.string.snapshot_delete_content_stuck else R.string.snapshot_delete_content_waits, ref.text("name").orEmpty()))
      deletesData(content) -> ModuleDelete(warning = txt(R.string.snapshot_delete_lost))
      else -> ModuleDelete(note = txt(R.string.snapshot_delete_content_kept))
    }
  }

  private fun deletesData(content: JsonObject): Boolean = content.text("spec", "deletionPolicy") == "Delete"

  private fun page(obj: JsonObject, size: String?, rows: List<Pair<Txt, Txt>>, links: List<Pair<Txt, Ref>>): KindPage {
    val state = state(obj)
    val made = obj.text("spec", "volumeSnapshotClassName")?.ifEmpty { null }?.let { txt(R.string.link_class) to Ref("VolumeSnapshotClass", null, it, GROUP) }
    return KindPage(
      stats = listOfNotNull(size?.let { stat(it, R.string.stat_size) }),
      rows = rows,
      headline = state?.headline ?: txt(R.string.state_no_status),
      problem = state?.problem,
      health = state?.health,
      links = links + listOfNotNull(made),
    )
  }

  private fun deletion(policy: String): Txt =
    when (policy) {
      "Delete" -> txt(R.string.snapshot_deletion_delete)
      "Retain" -> txt(R.string.snapshot_deletion_retain)
      else -> raw(policy)
    }
}
