package casa.nerds.lookout.update

import android.content.SharedPreferences
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The check and the download of [Updater], apart from Android: the release found, its APK in
 * [dir], and when GitHub was last asked, kept in [prefs]. One step at a time: [Updater] holds
 * its lock around each. [onForget] runs when no release is waiting any more.
 */
internal class UpdateSteps(
  private val dir: File,
  private val prefs: SharedPreferences,
  private val client: UpdateClient,
  private val installed: InstalledBuild,
  private val available: Boolean,
  private val now: () -> Long = System::currentTimeMillis,
  private val onForget: () -> Unit = {},
) {
  private val releaseFile = File(dir, "release.json")

  init {
    val ran = prefs.getString(KEY_RAN, null)
    if (ran != installed.versionName) prefs.edit().putString(KEY_RAN, installed.versionName).putString(KEY_RAN_BEFORE, ran).apply()
  }

  val state = MutableStateFlow<UpdateState>(UpdateState.Idle)

  private val _lastCheck = MutableStateFlow(prefs.getLong(KEY_LAST_CHECK, 0).takeIf { it > 0 })

  /** When GitHub was last asked, in epoch milliseconds. */
  val lastCheck: StateFlow<Long?> = _lastCheck.asStateFlow()

  /** Why the last check, download or install failed. */
  val error = MutableStateFlow<UpdateError?>(null)

  private val _dismissed = MutableStateFlow(prefs.getLong(KEY_DISMISSED, 0))

  /** The versionCode whose toast the owner dismissed. */
  val dismissed: StateFlow<Long> = _dismissed.asStateFlow()

  fun dismiss(release: ReleaseManifest) {
    prefs.edit().putLong(KEY_DISMISSED, release.versionCode).apply()
    _dismissed.value = release.versionCode
  }

  /** Whether the automatic pass asks GitHub: never asked, asked [Updater.CHECK_EVERY_MS] ago or more, or the clock was set back since. */
  fun checkDue(): Boolean {
    val last = _lastCheck.value
    return last == null || now() - last !in 0 until Updater.CHECK_EVERY_MS
  }

  /**
   * What the release found would bring over the running build; without one, what the running build
   * brought over the one that ran here before it, by the list of the last check. Null when that is
   * not known: a first install, a stable release, or more than a list of changes ago.
   */
  fun news(): WhatsNew? {
    val release = state.value.release
    if (release != null) return WhatsNew.between(ReleaseChange.list(release.changes), from = installed.versionName, to = release.versionName)
    val before = prefs.getString(KEY_RAN_BEFORE, null) ?: return null
    return WhatsNew.between(ReleaseChange.list(prefs.getString(KEY_CHANGES, null)), from = before, to = installed.versionName)
  }

  fun apkOf(release: ReleaseManifest) = File(dir, "${release.sha256}.apk")

  fun settle(release: ReleaseManifest) {
    state.value = if (apkOf(release).exists()) UpdateState.Ready(release) else UpdateState.Available(release)
  }

  /** Picks up the release found by an earlier process, unless it is the one now running. */
  fun restore() {
    val channel = installed.channel
    val release = runCatching { releaseFile.readText() }.getOrNull()?.let { text -> channel?.let { runCatching { ReleaseManifest.parse(text, it) }.getOrNull() } }
    if (release != null && release.isNewerThan(installed.versionCode)) settle(release) else forget()
  }

  fun forget() {
    prefs.edit().remove(KEY_NOTIFIED).apply()
    dir.deleteRecursively()
    onForget()
    state.value = UpdateState.Idle
  }

  suspend fun check() {
    if (!available) return
    val channel = installed.channel ?: return
    val before = state.value
    state.value = UpdateState.Checking
    error.value = null
    val at = now()
    prefs.edit().putLong(KEY_LAST_CHECK, at).apply()
    _lastCheck.value = at
    try {
      val release = client.latest(channel)
      // Kept past the install: the build it brings tells them then.
      release?.changes?.let { prefs.edit().putString(KEY_CHANGES, it.toString()).apply() }
      if (release != null && release.isNewerThan(installed.versionCode)) {
        dir.mkdirs()
        releaseFile.writeText(release.encode())
        dir.listFiles()?.filter { it != apkOf(release) && it != releaseFile }?.forEach(File::delete)
        settle(release)
      } else {
        forget()
      }
    } catch (e: UpdateException) {
      error.value = UpdateError(UpdateError.Step.CHECK, e.message)
    } finally {
      // A check that failed or was cancelled (its screen was left) leaves what was known before it.
      if (state.value == UpdateState.Checking) state.value = before
    }
  }

  suspend fun download(release: ReleaseManifest, again: Boolean = false) {
    state.value = UpdateState.Downloading(release, 0f)
    error.value = null
    var newer: ReleaseManifest? = null
    var checked = false
    try {
      dir.mkdirs()
      client.download(release, apkOf(release)) { state.value = UpdateState.Downloading(release, it) }
    } catch (e: ReleaseGone) {
      // A newer build replaced it since the check: read the release again and take that one, once.
      if (!again) {
        checked = true
        check()
        newer = (state.value as? UpdateState.Available)?.release?.takeIf { it.versionCode != release.versionCode }
      }
      if (newer == null) error.value = UpdateError(UpdateError.Step.DOWNLOAD, e.message)
    } catch (e: UpdateException) {
      error.value = UpdateError(UpdateError.Step.DOWNLOAD, e.message)
    } finally {
      // Also when cut short, the state leaves Downloading; a fresh check that answered already
      // set its own, one that failed left the download's.
      if (newer == null && (!checked || state.value is UpdateState.Downloading)) settle(release)
    }
    newer?.let { download(it, again = true) }
  }

  companion object {
    const val KEY_NOTIFIED = "notified"
    private const val KEY_LAST_CHECK = "last-check"
    private const val KEY_DISMISSED = "toast-dismissed"

    /** The versionName of the build that runs, and of the one that ran before it. */
    private const val KEY_RAN = "ran"
    private const val KEY_RAN_BEFORE = "ran-before"

    /** The changes the last manifest read carried, as JSON. */
    private const val KEY_CHANGES = "changes"
  }
}
