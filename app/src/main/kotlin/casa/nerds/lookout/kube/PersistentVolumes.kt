package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The page of a PersistentVolume. */
object PersistentVolumes {
  /**
   * The claim [volume] is bound to, by its namespace and its name; null for one that is not bound. A volume
   * that was released still names its claim, and a claim made again under that name has another volume.
   */
  fun claimOf(volume: JsonObject): Pair<String, String>? =
    if (volume.text("status", "phase") != "Bound") null else volume.text("spec", "claimRef", "namespace").orEmpty() to volume.text("spec", "claimRef", "name").orEmpty()

  /**
   * What [volume] holds, where it is and what becomes of it when its claim is deleted. The claim
   * is a chip while it is bound: a released volume still names the one that is gone. [holds] are the
   * machines it is attached to. One whose storage should be gone ([VolumesLeft]) says so, with the
   * last [warning] about it; one kept with its files says what lets a claim take it again, as it
   * waits for the very claim that is gone, by its uid.
   */
  fun page(volume: JsonObject, holds: List<VolumeHold> = emptyList(), now: Instant = Instant.now(), warning: String? = null): KindPage {
    val left = VolumesLeft.since(volume, now)
    val claim = volume.text("spec", "claimRef", "name")
    val namespace = volume.text("spec", "claimRef", "namespace")
    val phase = volume.text("status", "phase")
    val held =
      when (phase.takeIf { claim != null }) {
        "Released", "Failed" -> R.string.volume_claim_deleted
        "Available" -> R.string.volume_kept_for
        else -> null
      }
    val kept = phase == "Released" && volume.text("spec", "persistentVolumeReclaimPolicy") == "Retain" && volume.text("spec", "claimRef", "uid") != null
    val rows =
      listOfNotNull(
        held?.let { row(R.string.label_claim, txt(it, listOfNotNull(namespace, claim).joinToString("/"))) },
        if (kept) row(R.string.label_use_again, txt(R.string.volume_use_again, listOfNotNull(namespace, claim).joinToString("/"))) else null,
        volume.text("spec", "persistentVolumeReclaimPolicy")?.let { row(R.string.label_reclaim_policy, reclaim(it)) },
        volume.list("spec", "accessModes").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_access, it.joinToString()) },
        volume.text("spec", "volumeMode")?.let { row(R.string.label_volume_mode, it) },
      )
    val links =
      listOfNotNull(
        claim?.takeIf { phase == "Bound" }?.let { txt(R.string.link_pvc) to Ref("PersistentVolumeClaim", namespace, it) },
        volume.text("spec", "storageClassName")?.ifEmpty { null }?.let { txt(R.string.link_class) to Ref("StorageClass", null, it, "storage.k8s.io") },
      )
    return KindPage(
      stats = listOfNotNull(volume.text("spec", "capacity", "storage")?.let { stat(it, R.string.stat_capacity) }),
      rows =
        rows +
          where(volume) +
          listOfNotNull(reachedFrom(volume)?.let { row(R.string.label_only_from, it) }) +
          holds.flatMap { h -> listOfNotNull(row(R.string.label_attachment, h.said(now)), h.way?.let { row(R.string.label_to_free, it) }) },
      links = links + holds.flatMap(VolumeHold::links),
      problem = left?.let { listOfNotNull(txt(R.string.volume_left, ObjectFacts.age(Duration.between(it, now))), (volume.text("status", "message")?.ifEmpty { null } ?: warning)?.let(::raw)).joined("\n") },
      health = left?.let { PageHealth.WARN },
    )
  }

  /** [page] with the machines a volume of a storage driver is attached to, and why its storage stays, read now. */
  suspend fun read(kube: KubeClient, volume: JsonObject, now: Instant): KindPage {
    val name = volume.text("metadata", "name")?.takeIf { volume.at("spec", "csi") != null }
    val warning = if (VolumesLeft.since(volume, now) == null) null else VolumesLeft.warnings(kube)[volume.text("metadata", "name")]
    return page(volume, name?.let { VolumeHolds.read(kube, it, mine = null) }.orEmpty(), now, warning)
  }

  private fun reclaim(policy: String): Txt =
    when (policy) {
      "Delete" -> txt(R.string.volume_reclaim_delete)
      "Retain" -> txt(R.string.volume_reclaim_retain)
      else -> raw(policy)
    }

  /** Where the files are: the storage and the name it gives the volume, a server and a path, a path on a node, or only the type of volume. */
  private fun where(volume: JsonObject): List<Pair<Txt, Txt>> {
    fun said(label: Int, vararg path: String) = volume.text("spec", *path)?.ifEmpty { null }?.let { row(label, it) }
    val type = (volume.at("spec") as? JsonObject)?.keys.orEmpty().firstOrNull { it !in COMMON }
    return when (type) {
      null -> emptyList()
      "csi" -> listOfNotNull(said(R.string.label_driver, type, "driver"), said(R.string.label_volume_handle, type, "volumeHandle"))
      "nfs" -> listOfNotNull(said(R.string.label_server, type, "server"), said(R.string.label_path, type, "path"))
      "hostPath", "local" -> listOfNotNull(said(R.string.label_path, type, "path"))
      else -> listOf(row(R.string.label_type, type))
    }
  }

  /** The nodes that can mount the volume, by their name or their labels; null when all can. */
  private fun reachedFrom(volume: JsonObject): Txt? =
    volume
      .list("spec", "nodeAffinity", "required", "nodeSelectorTerms")
      .mapNotNull { term ->
        val only = term.list("matchExpressions").singleOrNull()
        if (only != null && only.text("key") == HOSTNAME && only.text("operator") == "In") only.list("values").mapNotNull { it.text() }.joinToString() else LabelSelectors.text(term)
      }
      .takeIf { it.isNotEmpty() }
      ?.map(::raw)
      ?.joined(" · ")

  private const val HOSTNAME = "kubernetes.io/hostname"

  /** The fields of a volume's spec that do not say its type; the one left does. */
  private val COMMON =
    setOf("accessModes", "capacity", "claimRef", "mountOptions", "nodeAffinity", "persistentVolumeReclaimPolicy", "storageClassName", "volumeAttributesClassName", "volumeMode")
}
