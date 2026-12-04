package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The last objects opened, newest first, kept per cluster context. */
class RecentStore(context: Context) {
  private val prefs = context.getSharedPreferences("recents", Context.MODE_PRIVATE)
  private val serializer = ListSerializer(ObjectKey.serializer())
  private val _recents = MutableStateFlow<List<ObjectKey>>(emptyList())
  val recents: StateFlow<List<ObjectKey>> = _recents.asStateFlow()
  private var cluster: String? = null

  fun use(cluster: String?) {
    this.cluster = cluster
    _recents.value = cluster?.let { prefs.getString(it, null) }?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
  }

  fun opened(key: ObjectKey) {
    val c = cluster ?: return
    val next = (listOf(key) + _recents.value.filter { it != key }).take(MAX)
    _recents.value = next
    prefs.edit().putString(c, Json.encodeToString(serializer, next)).apply()
  }

  private companion object {
    const val MAX = 12
  }
}
