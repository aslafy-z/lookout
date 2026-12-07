package casa.nerds.lookout.widget

import android.content.Context

/**
 * What each widget was set to show, by its id: its clusters and whether object names show
 * while the app lock is on. Nothing of a cluster is kept here but its key.
 */
class WidgetSettings(context: Context) {
  private val prefs = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

  fun clusters(id: Int): WidgetClusters = WidgetClusters.of(prefs.getString("$id.clusters", null))

  fun namesWhenLocked(id: Int): Boolean = prefs.getBoolean("$id.names", false)

  fun set(id: Int, clusters: WidgetClusters, namesWhenLocked: Boolean) = prefs.edit().putString("$id.clusters", clusters.stored).putBoolean("$id.names", namesWhenLocked).apply()

  fun forget(ids: IntArray) = prefs.edit().apply { ids.forEach { remove("$it.clusters").remove("$it.names") } }.apply()
}

/** How the background reads of each cluster went, by cluster key. Times and counts only: nothing of a cluster. */
class ReadStatuses(context: Context) {
  private val prefs = context.getSharedPreferences("widget-reads", Context.MODE_PRIVATE)

  operator fun get(cluster: String): ReadStatus? {
    val triedAt = prefs.getLong("$cluster.tried", 0).takeIf { it > 0 } ?: return null
    val trouble = prefs.getString("$cluster.trouble", null)?.let { runCatching { ReadTrouble.valueOf(it) }.getOrNull() }
    return ReadStatus(triedAt, prefs.getInt("$cluster.failures", 0), trouble)
  }

  operator fun set(cluster: String, status: ReadStatus) =
    prefs.edit().putLong("$cluster.tried", status.triedAt).putInt("$cluster.failures", status.failures).putString("$cluster.trouble", status.trouble?.name).apply()
}
