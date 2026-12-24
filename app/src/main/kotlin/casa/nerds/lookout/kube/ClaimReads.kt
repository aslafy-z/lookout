package casa.nerds.lookout.kube

import java.time.Instant

/** What Now reads of the PersistentVolumeClaims of a cluster. */
object ClaimReads {
  /**
   * The claims of [kube] in trouble, as [Attention.claims] tells them. The StorageClasses, which
   * tell a claim that waits for its first pod from one that is stuck, are read only when a claim
   * is Pending.
   */
  suspend fun trouble(kube: KubeClient, now: () -> Instant = Instant::now): List<AttentionItem> {
    val claims = kube.access.list(Listed.CLAIMS) { namespace -> kube.get(KubeClient.collection("/api/v1", "persistentvolumeclaims", namespace) + "?resourceVersion=0", ClaimList.serializer()).items }
    val classes = if (claims.any { it.status.phase == "Pending" }) classes(kube) else null
    return Attention.claims(claims, classes, now())
  }

  private suspend fun classes(kube: KubeClient): List<StorageClass>? =
    try {
      kube.get("/apis/storage.k8s.io/v1/storageclasses?resourceVersion=0", StorageClassList.serializer()).items
    } catch (_: KubeApiException) {
      null
    }
}
