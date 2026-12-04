package casa.nerds.lookout.store

import android.content.Context
import android.content.SharedPreferences
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The last objects opened, newest first, and the objects pinned, both kept per cluster context. */
class RecentStore(context: Context) {
  private val prefs = context.getSharedPreferences("recents", Context.MODE_PRIVATE)
  private val pinPrefs = context.getSharedPreferences("pins", Context.MODE_PRIVATE)
  private val serializer = ListSerializer(ObjectKey.serializer())
  private val _recents = MutableStateFlow<List<ObjectKey>>(emptyList())
  val recents: StateFlow<List<ObjectKey>> = _recents.asStateFlow()
  private val _pins = MutableStateFlow<List<ObjectKey>>(emptyList())
  val pins: StateFlow<List<ObjectKey>> = _pins.asStateFlow()
  private var cluster: String? = null

  fun use(cluster: String?) {
    this.cluster = cluster
    _recents.value = read(prefs, cluster)
    _pins.value = read(pinPrefs, cluster)
  }

  fun opened(key: ObjectKey) {
    val c = cluster ?: return
    val next = (listOf(key) + _recents.value.filter { it != key }).take(MAX)
    _recents.value = next
    prefs.edit().putString(c, Json.encodeToString(serializer, next)).apply()
  }

  fun togglePin(key: ObjectKey) {
    val c = cluster ?: return
    val next = if (key in _pins.value) _pins.value - key else _pins.value + key
    _pins.value = next
    pinPrefs.edit().putString(c, Json.encodeToString(serializer, next)).apply()
  }

  /** Drops what was kept for clusters that are gone. */
  fun forget(clusters: Collection<String>) {
    prefs.edit().apply { clusters.forEach(::remove) }.apply()
    pinPrefs.edit().apply { clusters.forEach(::remove) }.apply()
  }

  private fun read(from: SharedPreferences, cluster: String?): List<ObjectKey> =
    cluster?.let { from.getString(it, null) }?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

  private companion object {
    const val MAX = 12
  }
}
