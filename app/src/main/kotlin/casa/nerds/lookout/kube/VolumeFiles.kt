package casa.nerds.lookout.kube

import kotlinx.serialization.Serializable

/** A PersistentVolume, down to what tells where a node holds its files. */
@Serializable data class PersistentVolume(val spec: PersistentVolumeSpec = PersistentVolumeSpec())

@Serializable
data class PersistentVolumeSpec(
  val volumeMode: String? = null,
  val hostPath: VolumeDirectory? = null,
  val local: VolumeDirectory? = null,
  val csi: CsiVolume? = null,
  val nfs: VolumeDirectory? = null,
)

@Serializable data class VolumeDirectory(val path: String = "")

@Serializable data class CsiVolume(val driver: String = "")

/** A pod that mounts a claim, with what names its directory on its node. */
data class VolumeUser(val pod: String, val uid: String, val node: String)

/** Where the files of a volume are on the node of a pod that mounts it, as the kubelet lays them out. */
object VolumeFiles {
  private const val PODS = "/var/lib/kubelet/pods"

  /** The running pods among [pods] that mount the claim [claim], each on a node: the ones whose node holds the files now. */
  fun users(claim: String, pods: List<KubePod>): List<VolumeUser> =
    pods
      .filter { p -> p.status.phase == "Running" && p.metadata.deletionTimestamp == null && p.spec.volumes.any { it.persistentVolumeClaim?.claimName == claim } }
      .mapNotNull { p -> p.spec.nodeName?.takeIf { p.metadata.uid.isNotEmpty() }?.let { VolumeUser(p.metadata.name, p.metadata.uid, it) } }

  /** Whether [volume] holds files at all: a block device handed raw to a pod has none to list. */
  fun hasFiles(volume: PersistentVolume?): Boolean = volume?.spec?.volumeMode != "Block"

  /**
   * The directory of the PersistentVolume [name] on the node of the pod [podUid]. A hostPath
   * or local volume is a directory of the node itself. A CSI volume is mounted for the pod
   * under the kubelet's directory, and so is an NFS one. For any other kind, and when the
   * volume could not be read ([volume] null), the pod's volumes directory is where to look.
   */
  fun path(name: String, volume: PersistentVolume?, podUid: String): String {
    val spec = volume?.spec
    val hostPath = spec?.hostPath?.path?.takeIf { it.startsWith("/") }
    val local = spec?.local?.path?.takeIf { it.startsWith("/") }
    return when {
      hostPath != null -> hostPath
      local != null -> local
      spec?.csi != null -> "$PODS/$podUid/volumes/kubernetes.io~csi/$name/mount"
      spec?.nfs != null -> "$PODS/$podUid/volumes/kubernetes.io~nfs/$name"
      else -> "$PODS/$podUid/volumes"
    }
  }
}
