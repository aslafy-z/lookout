package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The pages of a VolumeSnapshot and of the VolumeSnapshotContent that holds it. */
object VolumeSnapshots {
  const val GROUP = "snapshot.storage.k8s.io"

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
  @Suppress("UNUSED_PARAMETER") fun claim(snapshot: JsonObject, from: SavedFrom): Drafted? = null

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
