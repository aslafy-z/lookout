package casa.nerds.lookout.store

import android.content.Context
import android.content.SharedPreferences
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The last objects opened, newest first, the objects pinned and how often each is opened ([Uses]), all kept per cluster context, on this device only. */
class RecentStore(context: Context) {
  private val prefs = context.getSharedPreferences("recents", Context.MODE_PRIVATE)
  private val pinPrefs = context.getSharedPreferences("pins", Context.MODE_PRIVATE)
  private val serializer = ListSerializer(ObjectKey.serializer())
  private val _recents = MutableStateFlow<List<ObjectKey>>(emptyList())
  val recents: StateFlow<List<ObjectKey>> = _recents.asStateFlow()
  private val _pins = MutableStateFlow<List<ObjectKey>>(emptyList())
  val pins: StateFlow<List<ObjectKey>> = _pins.asStateFlow()
  private val usePrefs = context.getSharedPreferences("uses", Context.MODE_PRIVATE)
  private val useSerializer = MapSerializer(String.serializer(), Use.serializer())
  private val _uses = MutableStateFlow(Uses.NONE)
  val uses: StateFlow<Uses> = _uses.asStateFlow()
  private var cluster: String? = null

  fun use(cluster: String?) {
    this.cluster = cluster
    _recents.value = read(prefs, cluster)
    _pins.value = read(pinPrefs, cluster)
    val kept = cluster?.let { usePrefs.getString(it, null) }?.let { runCatching { Json.decodeFromString(useSerializer, it) }.getOrNull() }.orEmpty()
    _uses.value = Uses(kept, System.currentTimeMillis())
  }

  fun opened(key: ObjectKey) {
    val c = cluster ?: return
    val next = (listOf(key) + _recents.value.filter { it != key }).take(MAX)
    _recents.value = next
    prefs.edit().putString(c, Json.encodeToString(serializer, next)).apply()
    val used = _uses.value.opened(key.kind, key.namespace, key.name, System.currentTimeMillis())
    _uses.value = used
    usePrefs.edit().putString(c, Json.encodeToString(useSerializer, used.all)).apply()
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
    usePrefs.edit().apply { clusters.forEach(::remove) }.apply()
  }

  private fun read(from: SharedPreferences, cluster: String?): List<ObjectKey> =
    cluster?.let { from.getString(it, null) }?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

  private companion object {
    const val MAX = 12
  }
}
