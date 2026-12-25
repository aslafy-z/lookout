package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/**
 * What goes with a cluster, a pool, a filesystem or an object store of Rook. Rook holds each with a
 * finalizer while something it knows of is stored there, then deletes it in Ceph too, unless its
 * spec keeps it. Files put on a filesystem outside of its volumes do not hold it.
 */
internal object CephDeletes {
  private const val CLUSTER = "CephCluster"

  /** What makes Rook delete the images of a pool rather than wait until none is left. */
  private const val FORCE = "rook.io/force-deletion"

  /** The confirmation of a `cleanupPolicy` with which Rook wipes the disks of a cluster. */
  private const val WIPE = "yes-really-destroy-data"

  /** The field of a `cleanupPolicy` with which Rook does not look at the volumes that are left. */
  private const val VOLUMES = "allowUninstallWithVolumes"

  /** What is said of the delete of [kind] of [group] until it is read. A null group is one not known. */
  fun unread(kind: String, group: String?): ModuleDelete? =
    ModuleDelete(typed = true).takeIf { (group == null || group == Ceph.GROUP) && (kind == CLUSTER || CephPoolKind.of(kind) != null) }

  /** The same read now, of the object of [kind] at [path]; null when it is not one of Rook's. */
  suspend fun read(kube: KubeClient, kind: String, path: String): ModuleDelete? {
    val obj = kube.raw(path)
    return if (obj.text("apiVersion")?.substringBefore('/') == Ceph.GROUP) of(kind, obj) else null
  }

  /** What goes with [obj], a [kind] of Rook. */
  fun of(kind: String, obj: JsonObject): ModuleDelete =
    when (CephPoolKind.of(kind)) {
      CephPoolKind.BLOCK -> pool(obj)
      CephPoolKind.FILESYSTEM -> filesystem(obj)
      CephPoolKind.OBJECT_STORE -> store(obj)
      null -> cluster(obj)
    }

  private fun cluster(obj: JsonObject): ModuleDelete {
    val wiped = obj.text("spec", "cleanupPolicy", "confirmation") == WIPE
    return when {
      obj.on("external", "enable") -> kept(txt(R.string.delete_ceph_external))
      obj.on("cleanupPolicy", VOLUMES) -> lost(txt(if (wiped) R.string.delete_ceph_cluster_volumes_wiped else R.string.delete_ceph_cluster_volumes, VOLUMES))
      wiped -> lost(txt(R.string.delete_ceph_cluster_wiped))
      else -> kept(txt(R.string.delete_ceph_cluster))
    }
  }

  private fun pool(obj: JsonObject): ModuleDelete =
    if (obj.at("metadata", "annotations").text(FORCE).equals("true", ignoreCase = true)) lost(txt(R.string.delete_ceph_pool_forced, FORCE)) else kept(txt(R.string.delete_ceph_pool))

  private fun filesystem(obj: JsonObject): ModuleDelete =
    when {
      obj.list("spec", "dataPools").isEmpty() -> kept(txt(R.string.delete_ceph_filesystem_found))
      obj.on("preserveFilesystemOnDelete") -> kept(txt(R.string.delete_ceph_filesystem_kept, "preserveFilesystemOnDelete"))
      obj.on("preservePoolsOnDelete") -> kept(txt(R.string.delete_ceph_pools_kept, "preservePoolsOnDelete"))
      else -> lost(txt(R.string.delete_ceph_filesystem))
    }

  private fun store(obj: JsonObject): ModuleDelete {
    val zone = obj.text("spec", "zone", "name")?.ifEmpty { null }
    return when {
      obj.list("spec", "gateway", "externalRgwEndpoints").isNotEmpty() -> kept(txt(R.string.delete_ceph_external))
      zone != null -> kept(txt(R.string.delete_ceph_store_zone, zone))
      obj.on("preservePoolsOnDelete") -> kept(txt(R.string.delete_ceph_pools_kept, "preservePoolsOnDelete"))
      // Rook goes on without its check when it cannot get its access to the store, as for one in trouble.
      else -> lost(txt(R.string.delete_ceph_store))
    }
  }

  private fun lost(warning: Txt) = ModuleDelete(warning = warning, typed = true)

  private fun kept(note: Txt) = ModuleDelete(note = note)

  /** Whether the field of the spec under [keys] is on. */
  private fun JsonObject.on(vararg keys: String): Boolean = at("spec").text(*keys) == "true"
}
