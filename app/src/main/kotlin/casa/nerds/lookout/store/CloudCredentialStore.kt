package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.cloud.CloudCredentials
import casa.nerds.lookout.cloud.CredentialStore
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json

/**
 * The cloud credentials of each cluster, one file per cluster in the app's private storage,
 * encrypted like the kubeconfigs with a key of the Android Keystore. They are read and written
 * here only: no screen shows them once entered, no log or snapshot holds them, and Android's
 * backup leaves the app's files out.
 */
class CloudCredentialStore(context: Context, private val box: KeystoreBox = KeystoreBox()) {
  private val dir = File(context.filesDir, "cloud").apply { mkdirs() }
  private val json = Json { ignoreUnknownKeys = true }

  /** The credentials of [cluster], read and written on the caller's thread. */
  fun of(cluster: String): CredentialStore =
    object : CredentialStore {
      // Credentials that no longer open or decode are as good as none: the person enters them again.
      override fun read(): CloudCredentials? = runCatching { json.decodeFromString(CloudCredentials.serializer(), box.open(file(cluster).readBytes()).decodeToString()) }.getOrNull()

      override fun write(credentials: CloudCredentials?) {
        if (credentials == null) file(cluster).deleteWhole() else file(cluster).writeWhole(box.seal(json.encodeToString(CloudCredentials.serializer(), credentials).toByteArray()))
      }
    }

  fun forget(clusters: Collection<String>) = clusters.forEach { file(it).deleteWhole() }

  private fun file(cluster: String): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(cluster.toByteArray())
    return File(dir, digest.take(12).joinToString("") { "%02x".format(it) } + ".enc")
  }
}
