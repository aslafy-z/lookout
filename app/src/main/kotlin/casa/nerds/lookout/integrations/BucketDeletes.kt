package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.txt
import java.io.IOException
import kotlinx.serialization.json.JsonObject

/**
 * What goes with an ObjectBucketClaim, the claim of a bucket in an object store of Ceph. As with a
 * volume, the policy of what it is bound to decides: with `Delete` the bucket goes with all it
 * holds, unless its StorageClass names a bucket that was there before.
 */
internal object BucketDeletes {
  const val GROUP = "objectbucket.io"
  const val CLAIM = "ObjectBucketClaim"

  /** What is said of the delete of [kind] of [group] until it is read. A null group is one not known. */
  fun unread(kind: String, group: String?): ModuleDelete? = ModuleDelete(typed = true).takeIf { kind == CLAIM && (group == null || group == GROUP) }

  /** The same read now, of the claim at [path]; null when it is not one of these. */
  suspend fun read(kube: KubeClient, path: String): ModuleDelete? {
    val claim = kube.raw(path)
    val api = claim.text("apiVersion")?.takeIf { it.substringBefore('/') == GROUP } ?: return null
    val made = claim.text("spec", "objectBucketName")?.ifEmpty { null } ?: return ModuleDelete()
    val bucket = there(kube, "/apis/$api/objectbuckets/" + ApiPath.segment(made)) ?: return ModuleDelete()
    val name = bucket.text("spec", "endpoint", "bucketName") ?: made
    val policy = bucket.text("spec", "reclaimPolicy") ?: return ModuleDelete()
    return when {
      policy != "Delete" -> ModuleDelete(note = txt(R.string.delete_bucket_keeps, name, policy))
      shared(kube, bucket.text("spec", "storageClassName").orEmpty()) -> ModuleDelete(note = txt(R.string.delete_bucket_shared, name))
      else -> ModuleDelete(warning = txt(R.string.delete_bucket_lost, name), typed = true)
    }
  }

  /** How many of [claims] take their bucket with them, by the ObjectBuckets of the cluster, read at once. */
  suspend fun losing(kube: KubeClient, claims: List<JsonObject>): Int {
    val made = claims.mapNotNull { it.text("spec", "objectBucketName")?.ifEmpty { null } }.toSet()
    val api = claims.firstNotNullOfOrNull { it.text("apiVersion") }
    if (made.isEmpty() || api == null) return made.size
    val buckets = kube.raw("/apis/$api/objectbuckets").list("items").filter { it.text("metadata", "name") in made && it.text("spec", "reclaimPolicy") == "Delete" }
    return buckets.groupBy { it.text("spec", "storageClassName").orEmpty() }.filter { (name, _) -> !shared(kube, name) }.values.sumOf { it.size }
  }

  /** Whether the StorageClass [name] is gone or names a bucket of its own: Rook then takes the access back and leaves the bucket. One that cannot be read is not. */
  private suspend fun shared(kube: KubeClient, name: String): Boolean =
    try {
      val made = if (name.isEmpty()) null else there(kube, "/apis/storage.k8s.io/v1/storageclasses/" + ApiPath.segment(name))
      made == null || !made.text("parameters", "bucketName").isNullOrEmpty()
    } catch (_: IOException) {
      false
    }

  /** The object at [path], null when there is none. */
  private suspend fun there(kube: KubeClient, path: String): JsonObject? =
    try {
      kube.raw(path)
    } catch (e: KubeApiException) {
      if (e.code == 404) null else throw e
    }
}
