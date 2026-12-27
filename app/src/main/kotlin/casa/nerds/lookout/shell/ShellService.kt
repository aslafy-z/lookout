package casa.nerds.lookout.shell

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.MainActivity
import casa.nerds.lookout.R
import casa.nerds.lookout.data.OpenShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps the process running while a shell is open, so its connection outlives a look at another
 * app: Android freezes an app ten seconds after it was left and cuts its connections. How long a
 * shell may be left is up to its window ([casa.nerds.lookout.data.ShellWindow]). The sessions run
 * in their screens and are listed in [LookoutApplication.openShells]; the service ends with the
 * last one.
 */
class ShellService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val app
    get() = application as LookoutApplication

  /** The last start asked for: a stop that names it leaves alone a service another shell just asked for. */
  private var started: Int? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.shells_channel), NotificationManager.IMPORTANCE_LOW))
    scope.launch { combine(app.openShells.open, app.lock.enabled) { shells, _ -> shells }.collect(::show) }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    started = startId
    // Each start has to enter the foreground, even to leave at once.
    enterForeground(notification(app.openShells.open.value.lastOrNull()))
    show(app.openShells.open.value)
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  /** One notification for the latest of [shells]; without any, the service ends. */
  private fun show(shells: List<OpenShell>) {
    val start = started ?: return
    val last = shells.lastOrNull()
    if (last == null) stopSelf(start) else enterForeground(notification(last))
  }

  private fun enterForeground(notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, notification)
  }

  /** A tap comes back to the shell. With the app lock on, no object is named, as on the widget: both are seen without the unlock. */
  private fun notification(shell: OpenShell?): Notification {
    val back = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    return Notification.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.ic_mark)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setCategory(Notification.CATEGORY_SERVICE)
      .setContentTitle(if (shell == null || app.lock.enabled.value) getString(R.string.shell_notify_unnamed) else getString(R.string.shell_notify_title, shell.name))
      .setContentText(getString(R.string.shell_notify_text))
      .setSubText(shell?.let { app.clusters.names.value[it.clusterKey] })
      .setContentIntent(PendingIntent.getActivity(this, 0, back, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
      .build()
  }

  companion object {
    private const val CHANNEL = "shells"

    /** Clear of the notifications of updates, port-forwards and drains. */
    private const val ID = 300_000

    /** Starts the service for the shells that are open; called from the app in front, as one opens. */
    fun start(context: Context) {
      try {
        context.startForegroundService(Intent(context, ShellService::class.java))
      } catch (_: IllegalStateException) {
        // The app was left in that very moment and Android allows no service any more: the shell lasts as long as the process runs.
      }
    }
  }
}
