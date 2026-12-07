package casa.nerds.lookout.widget

import android.content.Context

/**
 * What each widget was set to show, by its id: the key of a stored cluster (none for the one in
 * use) and whether object names show while the app lock is on. Nothing of a cluster is kept here.
 */
class WidgetSettings(context: Context) {
  private val prefs = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

  fun cluster(id: Int): String? = prefs.getString("$id.cluster", null)

  fun namesWhenLocked(id: Int): Boolean = prefs.getBoolean("$id.names", false)

  fun set(id: Int, cluster: String?, namesWhenLocked: Boolean) =
    prefs.edit().apply { if (cluster == null) remove("$id.cluster") else putString("$id.cluster", cluster) }.putBoolean("$id.names", namesWhenLocked).apply()

  fun forget(ids: IntArray) = prefs.edit().apply { ids.forEach { remove("$it.cluster").remove("$it.names") } }.apply()
}
