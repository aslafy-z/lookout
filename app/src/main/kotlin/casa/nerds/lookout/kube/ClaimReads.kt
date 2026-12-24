package casa.nerds.lookout.kube

import java.io.IOException
import java.time.Instant

/** What Now reads of the PersistentVolumeClaims of a cluster. */
object ClaimReads {
  /**
   * The claims of [kube] in trouble, as [Attention.claims] tells them. The StorageClasses, which
   * tell a claim that waits for its first pod from one that is stuck, are read only when a claim
   * is Pending, and the volume of a claim only once it is listed as being deleted, for the first
   * [VOLUMES] of them.
   */
  suspend fun trouble(kube: KubeClient, now: () -> Instant = Instant::now): List<AttentionItem> {
    val claims = kube.access.list(Listed.CLAIMS) { namespace -> kube.get(KubeClient.collection("/api/v1", "persistentvolumeclaims", namespace) + "?resourceVersion=0", ClaimList.serializer()).items }
    val classes = if (claims.any { it.status.phase == "Pending" }) classes(kube) else null
    val items = Attention.claims(claims, classes, now())
    val leaving = items.filterIsInstance<AttentionItem.LeavingClaim>().take(VOLUMES)
    if (leaving.isEmpty()) return items
    val volumes = claims.associate { (it.metadata.namespace to it.metadata.name) to it.spec.volumeName }
    val policies = leaving.associateWith { policy(kube, volumes[it.namespace to it.name]) }
    return items.map { if (it is AttentionItem.LeavingClaim) it.copy(policy = policies[it]) else it }
  }

  /** What happens to [volume] once its claim is gone, its reclaim policy; null without a volume, or when it cannot be read. */
  suspend fun policy(kube: KubeClient, volume: String?): String? =
    try {
      volume?.ifEmpty { null }?.let { kube.raw("/api/v1/persistentvolumes/$it").text("spec", "persistentVolumeReclaimPolicy") }
    } catch (_: IOException) {
      null
    }

  /** What the Pending [claim] waits for ([ClaimWaits.of]), its class read from [kube]; null for one that waits for nothing. */
  suspend fun wait(kube: KubeClient, claim: Claim, users: List<KubePod>?, maker: String?): ClaimWait? {
    if (claim.status.phase != "Pending") return null
    val classes =
      try {
        classes(kube)
      } catch (_: IOException) {
        null
      }
    return ClaimWaits.of(claim, classes, users, maker)
  }

  private const val VOLUMES = 5

  private suspend fun classes(kube: KubeClient): List<StorageClass>? =
    try {
      kube.get("/apis/storage.k8s.io/v1/storageclasses?resourceVersion=0", StorageClassList.serializer()).items
    } catch (_: KubeApiException) {
      null
    }
}
