package casa.nerds.lookout.store

import android.content.Context
import android.content.SharedPreferences
import casa.nerds.lookout.kube.WriteAction
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * How many replicas each workload had when Lookout took it to 0, by cluster key: nothing on the
 * cluster tells it, and its Scale sheet offers to go back to it. It stays on the device.
 */
class ScaledDown(private val prefs: SharedPreferences) {
  constructor(context: Context) : this(context.getSharedPreferences("scaled_down", Context.MODE_PRIVATE))

  private val serializer = MapSerializer(String.serializer(), Int.serializer())

  /** The count the workload of [scale] was taken to 0 from; null when Lookout did not take it there. */
  fun before(cluster: String, scale: WriteAction.Scale): Int? = kept(cluster)[key(scale)]

  /** Keeps the count [scale] left for 0; one that ends above 0 drops what was kept of its workload. */
  fun sent(cluster: String, scale: WriteAction.Scale) {
    val kept = kept(cluster)
    val next =
      when {
        scale.to > 0 -> kept - key(scale)
        scale.from > 0 -> kept + (key(scale) to scale.from)
        else -> kept
      }
    if (next != kept) prefs.edit().apply { if (next.isEmpty()) remove(cluster) else putString(cluster, Json.encodeToString(serializer, next)) }.apply()
  }

  /** Drops what was kept for clusters that are gone. */
  fun forget(clusters: Collection<String>) = prefs.edit().apply { clusters.forEach(::remove) }.apply()

  private fun kept(cluster: String): Map<String, Int> =
    prefs.getString(cluster, null)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

  private fun key(scale: WriteAction.Scale) = "${scale.kind}/${scale.namespace}/${scale.name}"
}
