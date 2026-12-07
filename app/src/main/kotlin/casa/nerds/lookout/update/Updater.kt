package casa.nerds.lookout.update

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import androidx.core.content.IntentCompat
import casa.nerds.lookout.MainActivity
import casa.nerds.lookout.R
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface UpdateState {
  /** No newer release is known. */
  data object Idle : UpdateState

  data object Checking : UpdateState

  /** A newer release exists and is not on the phone yet. */
  data class Available(val release: ReleaseManifest) : UpdateState

  data class Downloading(val release: ReleaseManifest, val progress: Float) : UpdateState

  /** The APK is on the phone and matched its SHA-256. */
  data class Ready(val release: ReleaseManifest) : UpdateState

  data class Installing(val release: ReleaseManifest) : UpdateState
}

/**
 * Finds, downloads and installs newer releases of the installed build's channel.
 *
 * With updates on, [auto] runs when the app comes to the front and once a day from [UpdateJob].
 * It asks GitHub at most every [CHECK_EVERY_MS], downloads a newer APK only on an unmetered
 * network, then installs it without a prompt when Android allows that (Lookout installed the
 * running build itself, Android 12 or later) and the app is not on screen. In every other case
 * it posts a notification and Settings offers the install, which Android asks to confirm.
 * [check], [download] and [install] are the same steps on request, updates on or off.
 */
class Updater(
  private val context: Application,
  private val scope: CoroutineScope,
  private val settings: UpdateSettings,
  private val client: UpdateClient,
) {
  private val prefs = context.getSharedPreferences(UpdateSettings.PREFS, Context.MODE_PRIVATE)
  /**
   * The release found and its downloaded APK are cache: clearing the app's cache forgets them,
   * and Android may reclaim the space (the next check finds and downloads it again).
   */
  private val dir = File(context.cacheDir, "updates")
  private val releaseFile = File(dir, "release.json")
  private val notifications = context.getSystemService(NotificationManager::class.java)
  private val installed = settings.installed

  /** One check, download or install at a time. */
  private val mutex = Mutex()

  private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
  val state: StateFlow<UpdateState> = _state.asStateFlow()

  private val _lastCheck = MutableStateFlow(prefs.getLong(KEY_LAST_CHECK, 0).takeIf { it > 0 })

  /** When GitHub was last asked, in epoch milliseconds. */
  val lastCheck: StateFlow<Long?> = _lastCheck.asStateFlow()

  private val _error = MutableStateFlow<String?>(null)

  /** Why the last check, download or install failed. */
  val error: StateFlow<String?> = _error.asStateFlow()

  private val _dismissed = MutableStateFlow(prefs.getLong(KEY_DISMISSED, 0))

  /** The versionCode whose toast the owner dismissed: that release only keeps the dot on the Settings gear. */
  val dismissed: StateFlow<Long> = _dismissed.asStateFlow()

  fun dismiss(release: ReleaseManifest) {
    prefs.edit().putLong(KEY_DISMISSED, release.versionCode).apply()
    _dismissed.value = release.versionCode
  }

  @Volatile private var visibleActivities = 0

  /** The last install session committed; only its results count. */
  @Volatile private var session: Int? = null

  /** Android shows its confirmation of [session] and has not answered. */
  @Volatile private var confirming = false

  fun start() {
    if (!settings.available) {
      // A store install or a local build: nothing is checked, scheduled or installed, and what
      // an earlier build left behind goes.
      UpdateJob.cancel(context)
      scope.launch { forget() }
      return
    }
    notifications.createNotificationChannel(NotificationChannel(NOTIFICATIONS, context.getString(R.string.updates_section), NotificationManager.IMPORTANCE_LOW))
    context.registerActivityLifecycleCallbacks(
      object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
          if (++visibleActivities == 1) {
            leaveUnansweredConfirm()
            scope.launch { auto() }
          }
        }

        override fun onActivityStopped(activity: Activity) {
          visibleActivities--
        }

        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
      }
    )
    scope.launch {
      mutex.withLock { restore() }
      settings.enabled.collectLatest { on ->
        if (on) {
          UpdateJob.schedule(context)
          auto()
        } else {
          UpdateJob.cancel(context)
        }
      }
    }
  }

  /** Whether the next install needs no confirmation: Lookout is the installer on record and may install apps. */
  fun installsSilently(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
      context.packageManager.canRequestPackageInstalls() &&
      context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName == context.packageName

  /** The automatic pass; see the class comment for its rule. Does nothing while updates are off. */
  suspend fun auto() =
    mutex.withLock {
      if (!settings.enabled.value) return@withLock
      val last = _lastCheck.value
      if (last == null || System.currentTimeMillis() - last !in 0 until CHECK_EVERY_MS) checkLocked()
      (_state.value as? UpdateState.Available)?.let { found ->
        if (!context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) downloadLocked(found.release)
      }
      (_state.value as? UpdateState.Ready)?.let { ready ->
        if (visibleActivities == 0 && installsSilently()) installLocked(ready.release, unattended = true) else notifyReady(ready.release, again = false)
      }
    }

  /** Asks GitHub now. */
  suspend fun check() = mutex.withLock { checkLocked() }

  /** Downloads the release found, on any network. */
  suspend fun download() = mutex.withLock { (_state.value as? UpdateState.Available)?.let { downloadLocked(it.release) } }

  /** Hands the downloaded release to Android, which asks to confirm unless [installsSilently]. */
  fun install() {
    scope.launch { mutex.withLock { (_state.value as? UpdateState.Ready)?.let { installLocked(it.release, unattended = false) } } }
  }

  private fun apkOf(release: ReleaseManifest) = File(dir, "${release.sha256}.apk")

  private fun settle(release: ReleaseManifest) {
    _state.value = if (apkOf(release).exists()) UpdateState.Ready(release) else UpdateState.Available(release)
  }

  /** Picks up the release found by an earlier process, unless it is the one now running. */
  private fun restore() {
    val channel = installed.channel
    // A release in the settings or an APK in private files is never read: both are removed.
    prefs.edit().remove(KEY_RELEASE).apply()
    File(context.noBackupFilesDir, "updates").deleteRecursively()
    val release = runCatching { releaseFile.readText() }.getOrNull()?.let { text -> channel?.let { runCatching { ReleaseManifest.parse(text, it) }.getOrNull() } }
    if (release != null && release.isNewerThan(installed.versionCode)) settle(release) else forget()
  }

  private fun forget() {
    prefs.edit().remove(KEY_NOTIFIED).apply()
    dir.deleteRecursively()
    notifications.cancel(NOTIFY_READY)
    _state.value = UpdateState.Idle
  }

  private suspend fun checkLocked() {
    if (!settings.available) return
    val channel = installed.channel ?: return
    val before = _state.value
    _state.value = UpdateState.Checking
    _error.value = null
    val now = System.currentTimeMillis()
    prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
    _lastCheck.value = now
    try {
      val release = client.latest(channel)
      if (release != null && release.isNewerThan(installed.versionCode)) {
        dir.mkdirs()
        releaseFile.writeText(release.encode())
        dir.listFiles()?.filter { it != apkOf(release) && it != releaseFile }?.forEach(File::delete)
        settle(release)
      } else {
        forget()
      }
    } catch (e: UpdateException) {
      _error.value = e.message
    } finally {
      // A check that failed or was cancelled (its screen was left) leaves what was known before it.
      if (_state.value == UpdateState.Checking) _state.value = before
    }
  }

  private suspend fun downloadLocked(release: ReleaseManifest, again: Boolean = false) {
    _state.value = UpdateState.Downloading(release, 0f)
    _error.value = null
    var newer: ReleaseManifest? = null
    var checked = false
    try {
      dir.mkdirs()
      client.download(release, apkOf(release)) { _state.value = UpdateState.Downloading(release, it) }
    } catch (e: ReleaseGone) {
      // A newer build replaced it since the check: read the release again and take that one, once.
      if (!again) {
        checked = true
        checkLocked()
        newer = (_state.value as? UpdateState.Available)?.release?.takeIf { it.versionCode != release.versionCode }
      }
      if (newer == null) _error.value = e.message
    } catch (e: UpdateException) {
      _error.value = e.message
    } finally {
      // Also when cut short, the state leaves Downloading; a fresh check already set its own.
      if (newer == null && !checked) settle(release)
    }
    newer?.let { downloadLocked(it, again = true) }
  }

  private suspend fun installLocked(release: ReleaseManifest, unattended: Boolean) =
    withContext(Dispatchers.IO) {
      _state.value = UpdateState.Installing(release)
      _error.value = null
      val apk = apkOf(release)
      val installer = context.packageManager.packageInstaller
      // A session left at its confirmation would wait there next to the new one.
      session?.let { runCatching { installer.abandonSession(it) } }
      session = null
      confirming = false
      val params =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
          setAppPackageName(context.packageName)
          setSize(apk.length())
          // Honoured only when [installsSilently]; otherwise Android still asks.
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
      try {
        val id = installer.createSession(params)
        session = id
        installer.openSession(id).use { session ->
          session.openWrite("lookout.apk", 0, apk.length()).use { out ->
            apk.inputStream().use { it.copyTo(out) }
            session.fsync(out)
          }
          if (unattended) prefs.edit().putLong(KEY_UNATTENDED, release.versionCode).commit()
          val result = Intent(context, InstallReceiver::class.java).putExtra(EXTRA_UNATTENDED, unattended)
          // Mutable: Android adds the session's status to it.
          session.commit(PendingIntent.getBroadcast(context, id, result, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
        }
      } catch (e: Exception) {
        // The installer refuses with more than I/O errors (a session limit, a bad size).
        installFailed(release, e.message)
      }
    }

  private fun installFailed(release: ReleaseManifest, why: String?) {
    _error.value = context.getString(R.string.update_not_installed, release.versionName, why ?: context.getString(R.string.update_no_reason))
    settle(release)
  }

  /** What Android answered to the session committed by [installLocked]. A successful install ends the process instead. */
  internal fun onInstallResult(result: Intent) {
    if (result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != session) return
    val release = (_state.value as? UpdateState.Installing)?.release ?: return
    confirming = false
    when (result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_SUCCESS -> Unit
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        val confirm = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent::class.java)
        if (confirm != null && visibleActivities > 0 && !result.getBooleanExtra(EXTRA_UNATTENDED, false)) {
          confirming = true
          context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
          // Nobody is there to confirm: drop the session and leave the install to a tap.
          runCatching { context.packageManager.packageInstaller.abandonSession(result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)) }
          settle(release)
          notifyReady(release, again = true)
        }
      }
      PackageInstaller.STATUS_FAILURE_ABORTED -> settle(release)
      else -> installFailed(release, result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
  }

  /**
   * The app is back in front while Android's confirmation has not answered: it was left with
   * Home or Recents, and the release is ready to install again. The session stays as it is until
   * the next install, so a confirmation given a moment ago still installs.
   */
  private fun leaveUnansweredConfirm() {
    if (!confirming) return
    confirming = false
    (_state.value as? UpdateState.Installing)?.let { settle(it.release) }
  }

  /** Says once per release that it waits for a tap; [again] repeats it. */
  private fun notifyReady(release: ReleaseManifest, again: Boolean) {
    if (!again && prefs.getLong(KEY_NOTIFIED, 0) == release.versionCode) return
    prefs.edit().putLong(KEY_NOTIFIED, release.versionCode).apply()
    val open = Intent(context, MainActivity::class.java).setAction(ACTION_INSTALL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    notifications.notify(
      NOTIFY_READY,
      Notification.Builder(context, NOTIFICATIONS)
        .setSmallIcon(R.drawable.ic_mark)
        .setContentTitle(context.getString(R.string.updates_notify_ready, release.versionName))
        .setContentText(context.getString(R.string.updates_notify_ready_text))
        .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .setAutoCancel(true)
        .build(),
    )
  }

  /** Runs in the new build after any update: says so when nobody was there to see the install. */
  internal fun onUpdated() {
    val unattended = prefs.getLong(KEY_UNATTENDED, 0)
    prefs.edit().remove(KEY_UNATTENDED).apply()
    if (unattended != installed.versionCode) return
    notifications.notify(
      NOTIFY_DONE,
      Notification.Builder(context, NOTIFICATIONS)
        .setSmallIcon(R.drawable.ic_mark)
        .setContentTitle(context.getString(R.string.updates_notify_done, installed.versionName))
        .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setAutoCancel(true)
        .build(),
    )
  }

  companion object {
    /** Opens [MainActivity] on the install of the downloaded release. */
    const val ACTION_INSTALL = "casa.nerds.lookout.action.INSTALL_UPDATE"
    /** Each return to the app checks again after this long: edge reads one small file, no API call. */
    const val CHECK_EVERY_MS = 10 * 60 * 1000L
    private const val EXTRA_UNATTENDED = "unattended"
    private const val NOTIFICATIONS = "updates"
    private const val NOTIFY_READY = 1
    private const val NOTIFY_DONE = 2
    private const val KEY_LAST_CHECK = "last-check"
    private const val KEY_RELEASE = "release"
    private const val KEY_NOTIFIED = "notified"
    private const val KEY_UNATTENDED = "unattended"
    private const val KEY_DISMISSED = "toast-dismissed"
  }
}
