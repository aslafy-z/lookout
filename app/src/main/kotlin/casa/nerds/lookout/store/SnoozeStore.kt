package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.kube.Snooze
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The items of Now set aside in each cluster, by cluster key then by item key. They stay on the device. */
class SnoozeStore(context: Context) {
  private val prefs = context.getSharedPreferences("snoozes", Context.MODE_PRIVATE)
  private val serializer = MapSerializer(String.serializer(), Snooze.serializer())
  private val _all =
    MutableStateFlow(
      prefs.all.mapNotNull { (cluster, text) -> (text as? String)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }?.let { cluster to it } }.toMap()
    )
  val all: StateFlow<Map<String, Map<String, Snooze>>> = _all.asStateFlow()

  fun add(cluster: String, snoozes: Map<String, Snooze>) = change(cluster) { it + snoozes }

  fun remove(cluster: String, items: Set<String>) = change(cluster) { it - items }

  /** Drops what was kept for clusters that are gone. */
  fun forget(clusters: Collection<String>) {
    _all.value -= clusters.toSet()
    prefs.edit().apply { clusters.forEach(::remove) }.apply()
  }

  private fun change(cluster: String, change: (Map<String, Snooze>) -> Map<String, Snooze>) {
    val next = change(_all.value[cluster].orEmpty())
    _all.value = if (next.isEmpty()) _all.value - cluster else _all.value + (cluster to next)
    prefs.edit().apply { if (next.isEmpty()) remove(cluster) else putString(cluster, Json.encodeToString(serializer, next)) }.apply()
  }
}
