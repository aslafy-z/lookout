package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.cloud.aws.AwsConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The AWS profiles imported from `~/.aws/config` and `~/.aws/credentials`, one file next to the
 * cloud credentials, encrypted like them with a key of the Android Keystore. The access keys it
 * may hold are read here and by the sign-in sheet only, never shown or logged, and Android's
 * backup leaves the app's files out.
 */
class AwsProfileStore(context: Context, private val box: KeystoreBox = KeystoreBox()) {
  private val file = File(File(context.filesDir, "cloud").apply { mkdirs() }, "aws-profiles.enc")
  private val json = Json { ignoreUnknownKeys = true }
  private val _config = MutableStateFlow<AwsConfig?>(null)

  /** What was imported, null before the first import or the first [load]. */
  val config: StateFlow<AwsConfig?> = _config.asStateFlow()

  suspend fun load() {
    // A file that no longer opens or decodes is as good as none: the person imports it again.
    _config.value = withContext(Dispatchers.IO) { runCatching { json.decodeFromString(AwsConfig.serializer(), box.open(file.readBytes()).decodeToString()) }.getOrNull() }
  }

  /** Stores [imported] over what is stored: each file it holds replaces that file's part. */
  suspend fun import(imported: AwsConfig): AwsConfig =
    withContext(Dispatchers.IO) {
      val merged = imported.over(_config.value)
      file.writeWhole(box.seal(json.encodeToString(AwsConfig.serializer(), merged).toByteArray()))
      merged.also { _config.value = it }
    }

  suspend fun forget() {
    withContext(Dispatchers.IO) { file.deleteWhole() }
    _config.value = null
  }
}
