package casa.nerds.lookout.update

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The build that is running, and the [channel] it follows: the one of its versionName. Null for a
 * local build, which cannot update itself unless an [UpdateTestSource] makes it follow edge.
 */
data class InstalledBuild(val versionName: String, val versionCode: Long, val channel: Channel? = Channel.of(versionName))

/** Whether Lookout updates itself from the GitHub releases of its channel. Off until the owner turns it on. */
class UpdateSettings internal constructor(private val prefs: SharedPreferences, val installed: InstalledBuild, installer: String?, packageName: String) {

  /** With a [testSource] ([UpdateTestSource]), a local build follows edge. */
  constructor(context: Context, testSource: String? = null) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), installedOf(context, testSource != null), installerOf(context), context.packageName)

  /** False when an app store installed Lookout: the store updates it, and nothing of this feature shows or runs. */
  val sideloaded: Boolean = isSideload(installer, packageName)

  /**
   * Lookout installed the running build itself: an update the person confirmed in it. An install
   * by adb, a file manager or a store names another installer.
   */
  val selfInstalled: Boolean = installer == packageName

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

    private fun installedOf(context: Context, testing: Boolean): InstalledBuild =
      context.packageManager.getPackageInfo(context.packageName, 0).let {
        val name = it.versionName.orEmpty()
        InstalledBuild(name, it.longVersionCode, Channel.of(name) ?: Channel.EDGE.takeIf { testing })
      }

    private fun installerOf(context: Context): String? =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
      } else {
        @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(context.packageName)
      }
  }
}

/**
 * A source of releases in place of GitHub, to check the updater on an emulator: the URL in the
 * file [FILE] of the app's external files dir
 * (`/sdcard/Android/data/casa.nerds.lookout/files/update-source`), read when the app starts.
 * adb can write that file and, from Android 11, no other app can; earlier it is ignored. Whatever
 * the source serves, Android installs only an APK signed with the key of the installed build.
 */
object UpdateTestSource {
  const val FILE = "update-source"

  fun read(context: Context): String? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val dir = context.getExternalFilesDir(null) ?: return null
    return runCatching { File(dir, FILE).takeIf { it.isFile }?.readText() }.getOrNull()?.let(::parse)
  }

  /** The http or https URL [text] holds, without a trailing slash; null for anything else. */
  fun parse(text: String): String? = text.trim().toHttpUrlOrNull()?.toString()?.trimEnd('/')
}
