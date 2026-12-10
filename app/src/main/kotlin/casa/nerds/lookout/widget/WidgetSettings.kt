package casa.nerds.lookout.widget

import android.content.Context
import casa.nerds.lookout.data.FailureKind

/**
 * What each widget was set to show, by its id: its clusters and whether object names show
 * while the app lock is on; and, for every widget, how often they are read in the background.
 * Nothing of a cluster is kept here but its key.
 */
class WidgetSettings(context: Context) {
  private val prefs = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

  fun clusters(id: Int): WidgetClusters = WidgetClusters.of(prefs.getString("$id.clusters", null))

  fun namesWhenLocked(id: Int): Boolean = prefs.getBoolean("$id.names", false)

  fun set(id: Int, clusters: WidgetClusters, namesWhenLocked: Boolean) = prefs.edit().putString("$id.clusters", clusters.stored).putBoolean("$id.names", namesWhenLocked).apply()

  fun forget(ids: IntArray) = prefs.edit().apply { ids.forEach { remove("$it.clusters").remove("$it.names") } }.apply()

  val interval: RefreshInterval
    get() = RefreshInterval.of(prefs.getInt(INTERVAL, RefreshInterval.DEFAULT.minutes))

  /** Read in the background on an unmetered network (Wi-Fi) only. */
  val unmeteredOnly: Boolean
    get() = prefs.getBoolean(UNMETERED, false)

  fun setRefresh(interval: RefreshInterval, unmeteredOnly: Boolean) = prefs.edit().putInt(INTERVAL, interval.minutes).putBoolean(UNMETERED, unmeteredOnly).apply()

  private companion object {
    const val INTERVAL = "refresh.minutes"
    const val UNMETERED = "refresh.unmetered"
  }
}

/** How the background reads of each cluster went, by cluster key. Times and counts only: nothing of a cluster. */
class ReadStatuses(context: Context) {
  private val prefs = context.getSharedPreferences("widget-reads", Context.MODE_PRIVATE)

  operator fun get(cluster: String): ReadStatus? {
    val triedAt = prefs.getLong("$cluster.tried", 0).takeIf { it > 0 } ?: return null
    val trouble = prefs.getString("$cluster.failure", null)?.let { runCatching { FailureKind.valueOf(it) }.getOrNull() } ?: prefs.getString("$cluster.trouble", null)?.let(::before)
    return ReadStatus(triedAt, prefs.getInt("$cluster.failures", 0), trouble)
  }

  operator fun set(cluster: String, status: ReadStatus) =
    prefs.edit().putLong("$cluster.tried", status.triedAt).putInt("$cluster.failures", status.failures).putString("$cluster.failure", status.trouble?.name).remove("$cluster.trouble").apply()

  /** A failure stored by a version that kept fewer kinds, as the kind that says it best, until the next read. */
  private fun before(stored: String): FailureKind? =
    when (stored) {
      "UNREACHABLE" -> FailureKind.NO_ANSWER
      "SIGN_IN" -> FailureKind.SIGN_IN
      "OFFLINE" -> FailureKind.OFFLINE
      "CREDENTIALS" -> FailureKind.CREDENTIALS
      "CERTIFICATE" -> FailureKind.TLS
      "FORBIDDEN" -> FailureKind.FORBIDDEN
      else -> null
    }
}
