package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.talos.ResolvedTalosContext
import casa.nerds.lookout.talos.Talosconfig
import casa.nerds.lookout.talos.TalosconfigException
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** One imported talosconfig, encrypted at rest; importing another replaces it. */
class TalosStore(context: Context, private val box: KeystoreBox = KeystoreBox()) {

  private val file = File(context.filesDir, "talosconfig.enc")

  private val _context = MutableStateFlow<ResolvedTalosContext?>(null)

  /** The talosconfig's current context, or null when none is imported. */
  val context: StateFlow<ResolvedTalosContext?> = _context.asStateFlow()

  private val loaded = CompletableDeferred<Unit>()

  suspend fun load() =
    withContext(Dispatchers.IO) {
      if (file.exists()) _context.value = runCatching { current(box.open(file.readBytes()).decodeToString()) }.getOrNull()
      loaded.complete(Unit)
    }

  suspend fun awaitLoaded() = loaded.await()

  /** Validates and stores [text]; returns the context now in use. */
  suspend fun import(text: String): ResolvedTalosContext =
    withContext(Dispatchers.IO) {
      val resolved = current(text)
      file.writeBytes(box.seal(text.toByteArray()))
      _context.value = resolved
      resolved
    }

  private fun current(text: String): ResolvedTalosContext {
    val config = Talosconfig.parse(text)
    val name = config.context ?: config.contexts.keys.firstOrNull() ?: throw TalosconfigException("This talosconfig has no context")
    return config.resolve(name)
  }
}
