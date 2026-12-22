package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.oidc.OidcTokens
import casa.nerds.lookout.oidc.TokenStore
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json

/**
 * The OpenID Connect tokens of each cluster, one file per cluster in the app's private storage,
 * encrypted like the kubeconfigs. They are read and written here only: no screen shows them.
 */
class OidcTokenStore(context: Context, private val box: KeystoreBox = KeystoreBox()) {
  private val dir = File(context.filesDir, "oidc").apply { mkdirs() }
  private val json = Json { ignoreUnknownKeys = true }

  /** The tokens of [cluster], read and written on the caller's thread. */
  fun of(cluster: String): TokenStore =
    object : TokenStore {
      // Tokens that no longer open or decode are as good as none: the person signs in again.
      override fun read(): OidcTokens? = runCatching { json.decodeFromString(OidcTokens.serializer(), box.open(file(cluster).readBytes()).decodeToString()) }.getOrNull()

      override fun write(tokens: OidcTokens?) {
        if (tokens == null) file(cluster).deleteWhole() else file(cluster).writeWhole(box.seal(json.encodeToString(OidcTokens.serializer(), tokens).toByteArray()))
      }
    }

  fun forget(clusters: Collection<String>) = clusters.forEach { file(it).deleteWhole() }

  private fun file(cluster: String): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(cluster.toByteArray())
    return File(dir, digest.take(12).joinToString("") { "%02x".format(it) } + ".enc")
  }
}
