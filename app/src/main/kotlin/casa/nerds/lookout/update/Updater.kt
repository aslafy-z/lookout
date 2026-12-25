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
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.IntentCompat
import casa.nerds.lookout.MainActivity
import casa.nerds.lookout.R
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface UpdateState {
  /** The newer release it is about; null when there is none, or while the check asks. */
  val release: ReleaseManifest?
    get() = null

  /** No newer release is known. */
  data object Idle : UpdateState

  data object Checking : UpdateState

  /** A newer release exists and is not on the phone yet. */
  data class Available(override val release: ReleaseManifest) : UpdateState

  data class Downloading(override val release: ReleaseManifest, val progress: Float) : UpdateState

  /** The APK is on the phone and matched its SHA-256. */
  data class Ready(override val release: ReleaseManifest) : UpdateState

  data class Installing(override val release: ReleaseManifest) : UpdateState
}

/**
 * Finds, downloads and installs newer releases of the installed build's channel.
 *
 * With updates on, [auto] runs when the app comes to the front and once a day from [UpdateJob].
 * It asks GitHub at most every [CHECK_EVERY_MS], downloads a newer APK only on an unmetered
 * network, and posts a notification with an Install action. Nothing installs while Lookout is not
 * on screen: the install starts when it is opened ([installOnOpen]) or from that action, and
 * Android always asks to confirm it. [check], [download] and [install] are the same steps on
 * request, updates on or off.
 */
class Updater(
  private val context: Application,
  private val scope: CoroutineScope,
  private val settings: UpdateSettings,
  private val client: UpdateClient,
) {
  private val prefs = context.getSharedPreferences(UpdateSettings.PREFS, Context.MODE_PRIVATE)
  private val notifications = context.getSystemService(NotificationManager::class.java)
  private val installed = settings.installed

  /**
   * The release found and its downloaded APK are cache: clearing the app's cache forgets them,
   * and Android may reclaim the space (the next check finds and downloads it again).
   */
  private val steps = UpdateSteps(File(context.cacheDir, "updates"), prefs, client, installed, settings.available, onForget = { notifications.cancel(NOTIFY_READY) })

  /** One check, download or install at a time. */
  private val mutex = Mutex()

  private val _state = steps.state
  val state: StateFlow<UpdateState> = _state.asStateFlow()

  /** When GitHub was last asked, in epoch milliseconds. */
  val lastCheck: StateFlow<Long?> = steps.lastCheck

  private val _error = steps.error

  /** Why the last check, download or install failed. */
  val error: StateFlow<UpdateError?> = _error.asStateFlow()

  /** The versionCode whose toast the owner dismissed: that release only keeps the dot on the Settings gear. */
  val dismissed: StateFlow<Long> = steps.dismissed

  fun dismiss(release: ReleaseManifest) = steps.dismiss(release)

  /** What the release that waits would change, or without one what the running build changed ([UpdateSteps.news]). */
  fun news(): WhatsNew? = steps.news()

  @Volatile private var visibleActivities = 0

  /** The last install session committed; only its results count. */
  @Volatile private var session: Int? = null

  /** Android shows its confirmation of [session] and has not answered. */
  @Volatile private var confirming = false

  /** The release whose install an open of Lookout started in this process: later opens leave it to the toast and the notification. */
  @Volatile private var openedOn: Long? = null

  /** The release left by an earlier process is known. */
  private val restored = CompletableDeferred<Unit>()

  fun start() {
    if (!settings.available) {
      // A store install or a local build: nothing is checked, scheduled or installed, and what
      // an earlier build left behind goes.
      UpdateJob.cancel(context)
      scope.launch { steps.forget() }
      return
    }
    notifications.createNotificationChannel(NotificationChannel(NOTIFICATIONS, context.getString(R.string.updates_section), NotificationManager.IMPORTANCE_LOW))
    context.registerActivityLifecycleCallbacks(
      object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
          if (++visibleActivities == 1) {
            notifications.cancel(NOTIFY_UPDATED)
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
      restored.complete(Unit)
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

  /** The automatic pass; see the class comment for its rule. Does nothing while updates are off. */
  suspend fun auto() =
    mutex.withLock {
      if (!settings.enabled.value) return@withLock
      if (steps.checkDue()) steps.check()
      (_state.value as? UpdateState.Available)?.let { found ->
        if (!context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) steps.download(found.release)
      }
      (_state.value as? UpdateState.Ready)?.let { notifyReady(it.release, again = false) }
    }

  /** Asks GitHub now. */
  suspend fun check() = mutex.withLock { steps.check() }

  /** Downloads the release found, on any network. */
  suspend fun download() = mutex.withLock { (_state.value as? UpdateState.Available)?.let { steps.download(it.release) } }

  /** What the phone says about installs by Lookout now. */
  fun gate(): InstallGate =
    InstallGate(
      restriction = context.getSystemService(UserManager::class.java).let { users -> InstallBlock.RESTRICTIONS.firstOrNull(users::hasUserRestriction) },
      canRequestInstalls = context.packageManager.canRequestPackageInstalls(),
      samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true),
    )

  /**
   * Says why the install cannot start, before any session: a restriction, or the "Install
   * unknown apps" switch left off once the person was [asked]. True when it is blocked.
   */
  fun refuseIfBlocked(asked: Boolean): Boolean {
    val gate = gate()
    val block = InstallBlock.before(gate, asked) ?: return false
    // Under the lock, so a check running now does not clear it once it ends.
    scope.launch { mutex.withLock { blocked(BlockedInstall(block, gate.samsung, said = null)) } }
    return true
  }

  private fun blocked(blocked: BlockedInstall) {
    _error.value = UpdateError(UpdateError.Step.INSTALL, context.getString(R.string.update_blocked_short), blocked)
  }

  /** Hands the downloaded release to Android, which asks to confirm it. */
  fun install() {
    scope.launch { mutex.withLock { (_state.value as? UpdateState.Ready)?.let { installLocked(it.release) } } }
  }

  /**
   * Whether this open of Lookout, on screen, starts the install of the downloaded release: always
   * when [tapped] (the notification's Install action), otherwise as [InstallOnOpen.due] says.
   */
  suspend fun installOnOpen(tapped: Boolean): Boolean {
    if (!settings.available) return false
    restored.await()
    val ready = _state.value as? UpdateState.Ready ?: return false
    val go = tapped || InstallOnOpen.due(ready.release, settings.enabled.value, steps.dismissed.value, openedOn)
    if (go) openedOn = ready.release.versionCode
    return go
  }

  /** Leaves the downloaded release to a tap: the toast and Settings offer it, and the notification says it once. */
  fun leaveToTap() {
    (_state.value as? UpdateState.Ready)?.let { notifyReady(it.release, again = false) }
  }

  /** Picks up the release found by an earlier process, unless it is the one now running. */
  private fun restore() {
    // A release in the settings or an APK in private files is never read: both are removed.
    prefs.edit().remove(KEY_RELEASE).apply()
    File(context.noBackupFilesDir, "updates").deleteRecursively()
    steps.restore()
  }

  private suspend fun installLocked(release: ReleaseManifest) =
    withContext(Dispatchers.IO) {
      _state.value = UpdateState.Installing(release)
      _error.value = null
      val apk = steps.apkOf(release)
      val installer = context.packageManager.packageInstaller
      // A session left at its confirmation would wait there next to the new one.
      session?.let { val _ = runCatching { installer.abandonSession(it) } }
      session = null
      confirming = false
      val params =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
          setAppPackageName(context.packageName)
          setSize(apk.length())
        }
      try {
        val id = installer.createSession(params)
        session = id
        installer.openSession(id).use { session ->
          session.openWrite("lookout.apk", 0, apk.length()).use { out ->
            apk.inputStream().use { it.copyTo(out) }
            session.fsync(out)
          }
          val result = Intent(context, InstallReceiver::class.java)
          // Mutable: Android adds the session's status to it.
          session.commit(PendingIntent.getBroadcast(context, id, result, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
        }
      } catch (e: Exception) {
        // The installer refuses with more than I/O errors (a session limit, a bad size).
        installFailed(release, e.message)
      }
    }

  private fun installFailed(release: ReleaseManifest, why: String?) {
    _error.value = UpdateError(UpdateError.Step.INSTALL, context.getString(R.string.update_not_installed, release.versionName, why ?: context.getString(R.string.update_no_reason)))
    steps.settle(release)
  }

  /** What Android answered to the session committed by [installLocked]. A successful install ends the process instead. */
  internal fun onInstallResult(result: Intent) {
    if (result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != session) return
    val release = (_state.value as? UpdateState.Installing)?.release ?: return
    confirming = false
    when (val status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_SUCCESS -> Unit
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        val confirm = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent::class.java)
        if (confirm != null && visibleActivities > 0) {
          confirming = true
          context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
          // Nobody is there to confirm: drop the session and leave the install to a tap.
          val _ = runCatching { context.packageManager.packageInstaller.abandonSession(result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)) }
          steps.settle(release)
          notifyReady(release, again = true)
        }
      }
      else -> {
        val said = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "Install session ended with status $status: $said")
        val gate = gate()
        val block = InstallBlock.after(status, gate)
        when {
          block != null -> {
            blocked(BlockedInstall(block, gate.samsung, said))
            steps.settle(release)
          }
          status == PackageInstaller.STATUS_FAILURE_ABORTED -> steps.settle(release)
          else -> installFailed(release, said)
        }
      }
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
    (_state.value as? UpdateState.Installing)?.let { steps.settle(it.release) }
  }

  /**
   * Android replaced Lookout ([UpdatedReceiver]), in a process of the new build. Android ends the
   * old process with the install. From Android 17 it opens the task that showed Lookout again, in
   * this new process; before, the person is left where they were before Lookout, and Lookout
   * cannot open itself: the new process has no window, and Android refuses activity starts from
   * the background, whatever PendingIntent or install session carries them. So when Lookout
   * installed the build itself ([UpdateSettings.selfInstalled]), an install the person confirmed
   * in it, and no screen of Lookout is up [UPDATED_WAIT_MS] after the replacement, a heads-up
   * notification says so and opens Lookout on a tap. A screen that comes up after it removes it.
   */
  internal fun onUpdated() {
    if (!settings.selfInstalled || visibleActivities > 0) return
    notifications.createNotificationChannel(NotificationChannel(UPDATED, context.getString(R.string.updates_channel_updated), NotificationManager.IMPORTANCE_HIGH))
    val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    notifications.notify(
      NOTIFY_UPDATED,
      Notification.Builder(context, UPDATED)
        .setSmallIcon(R.drawable.ic_mark)
        .setContentTitle(context.getString(R.string.updates_notify_updated, installed.versionName))
        .setContentText(context.getString(R.string.updates_notify_updated_text))
        .setStyle(withNews(R.string.updates_notify_updated_text))
        .setContentIntent(PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .setCategory(Notification.CATEGORY_STATUS)
        .setAutoCancel(true)
        .build(),
    )
  }

  /** Says once per release that it waits: a tap opens Lookout, Install opens it on the install; [again] repeats it. */
  private fun notifyReady(release: ReleaseManifest, again: Boolean) {
    if (!again && prefs.getLong(UpdateSteps.KEY_NOTIFIED, 0) == release.versionCode) return
    prefs.edit().putLong(UpdateSteps.KEY_NOTIFIED, release.versionCode).apply()
    val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val install = Intent(open).setAction(ACTION_INSTALL)
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    notifications.notify(
      NOTIFY_READY,
      Notification.Builder(context, NOTIFICATIONS)
        .setSmallIcon(R.drawable.ic_mark)
        .setContentTitle(context.getString(R.string.updates_notify_ready, release.versionName))
        .setContentText(context.getString(R.string.updates_notify_ready_text))
        .setStyle(withNews(R.string.updates_notify_ready_text))
        .setContentIntent(PendingIntent.getActivity(context, 0, open, flags))
        .addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_mark), context.getString(R.string.updates_install), PendingIntent.getActivity(context, 1, install, flags)).build())
        .setAutoCancel(true)
        .build(),
    )
  }

  /** A notification opened wide: its [text], then the first changes of [news], a line each, and how many more there are. */
  private fun withNews(@StringRes text: Int): Notification.BigTextStyle {
    val news = steps.news()
    val first = news?.first(NEWS_LINES).orEmpty()
    val more = (news?.count ?: 0) - first.size
    val rest = if (more > 0) listOf(context.resources.getQuantityString(R.plurals.updates_news_more, more, more)) else emptyList()
    return Notification.BigTextStyle().bigText((listOf(context.getString(text)) + first.map { "• $it" } + rest).joinToString("\n"))
  }

  companion object {
    /** The changes a notification tells: Android cuts its text at some ten lines. */
    private const val NEWS_LINES = 5

    /** Opens [MainActivity] on the install of the downloaded release: the notification's Install action. */
    const val ACTION_INSTALL = "casa.nerds.lookout.action.INSTALL_UPDATE"

    /**
     * Whether an intent of [action] and [flags] asks for the install: the notification's Install action,
     * not the same intent replayed when its task is reopened from Recents.
     */
    fun asksInstall(action: String?, flags: Int): Boolean = action == ACTION_INSTALL && flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

    /** Each return to the app checks again after this long: edge reads one small file, no API call. */
    const val CHECK_EVERY_MS = 10 * 60 * 1000L
    private const val NOTIFICATIONS = "updates"
    private const val NOTIFY_READY = 1

    /** A heads-up channel of its own: the importance of a channel cannot change once created. */
    private const val UPDATED = "updated"
    private const val NOTIFY_UPDATED = 2

    /**
     * How long [UpdatedReceiver] waits before [onUpdated]: Android 17 opens Lookout again about a
     * second after the replacement, in an order with the broadcast that varies, and a notification
     * posted then cancelled at once may stay.
     */
    const val UPDATED_WAIT_MS = 3_000L
    private const val KEY_RELEASE = "release"
    private const val TAG = "LookoutUpdater"
  }
}
