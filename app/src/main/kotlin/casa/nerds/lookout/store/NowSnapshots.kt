package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.kube.AttentionItem
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Counts of the Now tiles; each is null until its call answers. */
@Serializable
data class NowSummary(
  val nodesReady: Int? = null,
  val nodes: Int? = null,
  val podsRunning: Int? = null,
  val pods: Int? = null,
  val warningsLastHour: Int? = null,
  /** Null when no Alertmanager is found or it is turned off, or until it answers. */
  val firingAlerts: Int? = null,
)

/** What Now last showed for a cluster, so a cold start opens on it while it reads again. */
@Serializable
data class NowSnapshot(
  val core: List<AttentionItem>?,
  val gitOps: List<AttentionItem>,
  val storage: List<AttentionItem>,
  val firstFailureLog: String?,
  val summary: NowSummary,
  /** Epoch milliseconds of the poll it comes from. */
  val savedAt: Long,
)

/** One encrypted snapshot per cluster, in the app's private storage. */
class NowSnapshots(context: Context, private val box: KeystoreBox = KeystoreBox()) {
  private val dir = File(context.filesDir, "now").apply { mkdirs() }
  private val json = Json { ignoreUnknownKeys = true }

  suspend fun read(cluster: String): NowSnapshot? =
    withContext(Dispatchers.IO) {
      // A snapshot from an older build that no longer decodes is just ignored.
      runCatching { json.decodeFromString(NowSnapshot.serializer(), box.open(file(cluster).readBytes()).decodeToString()) }.getOrNull()
    }

  suspend fun write(cluster: String, snapshot: NowSnapshot) =
    withContext(Dispatchers.IO) { runCatching { file(cluster).writeBytes(box.seal(json.encodeToString(NowSnapshot.serializer(), snapshot).toByteArray())) } }

  fun forget(clusters: Collection<String>) = clusters.forEach { file(it).delete() }

  private fun file(cluster: String): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(cluster.toByteArray())
    return File(dir, digest.take(12).joinToString("") { "%02x".format(it) } + ".enc")
  }
}
