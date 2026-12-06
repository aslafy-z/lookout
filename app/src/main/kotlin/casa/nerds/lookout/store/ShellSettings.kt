package casa.nerds.lookout.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the owner set for the shell: the size of the terminal's text, and per cluster the image of its debug containers, the namespace and image of its node shell pods, and the image of its Talos debug shells. */
class ShellSettings(context: Context) {
  private val prefs = context.getSharedPreferences("shell", Context.MODE_PRIVATE)

  private val _fontSize = MutableStateFlow(prefs.getInt(KEY_FONT, DEFAULT_FONT).coerceIn(MIN_FONT, MAX_FONT))

  /** The terminal's text size in sp, between [MIN_FONT] and [MAX_FONT]. */
  val fontSize: StateFlow<Int> = _fontSize.asStateFlow()

  /** Makes the terminal's text [by] sp larger, or smaller when negative, within the limits. */
  fun changeFontSize(by: Int) {
    val size = (_fontSize.value + by).coerceIn(MIN_FONT, MAX_FONT)
    prefs.edit().putInt(KEY_FONT, size).apply()
    _fontSize.value = size
  }

  /** The image the debug containers of [cluster] were last added with, if one was. */
  fun debugImage(cluster: String): String? = prefs.getString(KEY_DEBUG_IMAGE + cluster, null)

  fun setDebugImage(cluster: String, image: String) = prefs.edit().putString(KEY_DEBUG_IMAGE + cluster, image).apply()

  /** The namespace the node shell pods of [cluster] were last created in, if one was. */
  fun nodeNamespace(cluster: String): String? = prefs.getString(KEY_NODE_NAMESPACE + cluster, null)

  /** The image the node shell pods of [cluster] were last created with, if one was. */
  fun nodeImage(cluster: String): String? = prefs.getString(KEY_NODE_IMAGE + cluster, null)

  fun setNodeShell(cluster: String, namespace: String, image: String) = prefs.edit().putString(KEY_NODE_NAMESPACE + cluster, namespace).putString(KEY_NODE_IMAGE + cluster, image).apply()

  /** The image the Talos debug shells of [cluster] last ran from under [profile], if one did. */
  fun talosDebugImage(cluster: String, profile: String): String? = prefs.getString("$KEY_TALOS_DEBUG_IMAGE$profile|$cluster", null)

  fun setTalosDebugImage(cluster: String, profile: String, image: String) = prefs.edit().putString("$KEY_TALOS_DEBUG_IMAGE$profile|$cluster", image).apply()

  /** Drops what was kept for [clusters], which are gone. */
  fun forget(clusters: Collection<String>) {
    val editor = prefs.edit()
    clusters.forEach { cluster ->
      editor.remove(KEY_DEBUG_IMAGE + cluster).remove(KEY_NODE_NAMESPACE + cluster).remove(KEY_NODE_IMAGE + cluster)
      prefs.all.keys.filter { it.startsWith(KEY_TALOS_DEBUG_IMAGE) && it.endsWith("|$cluster") }.forEach { editor.remove(it) }
    }
    editor.apply()
  }

  companion object {
    const val MIN_FONT = 8
    const val MAX_FONT = 24
    private const val DEFAULT_FONT = 12
    private const val KEY_FONT = "font_size"
    private const val KEY_DEBUG_IMAGE = "debug_image|"
    private const val KEY_NODE_NAMESPACE = "node_namespace|"
    private const val KEY_NODE_IMAGE = "node_image|"
    private const val KEY_TALOS_DEBUG_IMAGE = "talos_debug_image|"
  }
}
