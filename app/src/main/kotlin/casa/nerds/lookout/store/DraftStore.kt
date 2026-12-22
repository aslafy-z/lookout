package casa.nerds.lookout.store

import casa.nerds.lookout.kube.SchemaSkeleton
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Names a text being written: the [cluster] it is for, by its key, and what it is [about], an object's path or a new object. */
data class DraftId(val cluster: String, val about: String)

/** A YAML text typed and not sent: the [text], the one the editor [opened] on, the object it was written from and the hints of its empty values. */
@Serializable data class KeptDraft(val text: String, val opened: String, val base: JsonObject, val hints: Map<String, SchemaSkeleton.Hint>? = null)

/** The texts typed and not sent, each in an encrypted file of [dir], so one outlives the process. A text is kept [KEEP_MS] after it was last typed in. */
class DraftStore(private val dir: File, private val box: SecretBox, private val now: () -> Long = System::currentTimeMillis) {
  private val json = Json { ignoreUnknownKeys = true }

  fun has(id: DraftId): Boolean = file(id).let { it.exists() && !old(it) }

  /** The text kept for [id] and when it was typed (epoch milliseconds); null when there is none, or none this build can read. */
  fun read(id: DraftId): Pair<KeptDraft, Long>? {
    if (!has(id)) return null
    val file = file(id)
    return runCatching { json.decodeFromString(KeptDraft.serializer(), box.open(file.readBytes()).decodeToString()) to file.lastModified() }.getOrNull()
  }

  fun seal(draft: KeptDraft): ByteArray = box.seal(json.encodeToString(KeptDraft.serializer(), draft).toByteArray())

  /** Puts [sealed] ([seal]) in place of what was kept for [id]. */
  fun write(id: DraftId, sealed: ByteArray) {
    dir.mkdirs()
    file(id).writeWhole(sealed)
  }

  fun drop(id: DraftId) = file(id).deleteWhole()

  /** Drops every text of [clusters]. */
  fun forget(clusters: Collection<String>) {
    val gone = clusters.map(::hash)
    dir.listFiles().orEmpty().filter { f -> gone.any { f.name.startsWith("$it-") } }.forEach { it.delete() }
  }

  /** Drops the texts past their time. */
  fun prune() = dir.listFiles().orEmpty().filter(::old).forEach { it.delete() }

  private fun old(file: File) = now() - file.lastModified() >= KEEP_MS

  private fun file(id: DraftId) = File(dir, "${hash(id.cluster)}-${hash(id.about)}.enc")

  private fun hash(of: String) = MessageDigest.getInstance("SHA-256").digest(of.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

  companion object {
    const val KEEP_MS = 24 * 3_600_000L
  }
}
