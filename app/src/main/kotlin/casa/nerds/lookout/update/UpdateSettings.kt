package casa.nerds.lookout.update

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** The build that is running. */
data class InstalledBuild(val versionName: String, val versionCode: Long) {
  /** Null for a local build: it follows no channel and cannot update itself. */
  val channel: Channel? = Channel.of(versionName)
}

/** Whether Lookout updates itself from the GitHub releases of its channel. Off until the owner turns it on. */
class UpdateSettings internal constructor(private val prefs: SharedPreferences, val installed: InstalledBuild, installer: String?, packageName: String) {

  constructor(context: Context) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), installedOf(context), installerOf(context), context.packageName)

  /** False when an app store installed Lookout: the store updates it, and nothing of this feature shows or runs. */
  val sideloaded: Boolean = isSideload(installer, packageName)

  /** Whether this install can update itself: sideloaded, and a build of a release channel. */
  val available: Boolean = sideloaded && installed.channel != null

  private val _enabled = MutableStateFlow(available && prefs.getBoolean(KEY_ENABLED, false))
  val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

  /** Turning it on has no effect unless [available]. */
  suspend fun setEnabled(on: Boolean) {
    if (!available) return
    withContext(Dispatchers.IO) { prefs.edit().putBoolean(KEY_ENABLED, on).commit() }
    _enabled.value = on
  }

  internal companion object {
    const val PREFS = "updates"
    private const val KEY_ENABLED = "enabled"

    private fun installedOf(context: Context): InstalledBuild =
      context.packageManager.getPackageInfo(context.packageName, 0).let { InstalledBuild(it.versionName.orEmpty(), it.longVersionCode) }

    private fun installerOf(context: Context): String? =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
      } else {
        @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName)
      }
  }
}
