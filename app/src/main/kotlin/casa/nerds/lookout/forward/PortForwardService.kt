package casa.nerds.lookout.forward

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.ClipData
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.MainActivity
import casa.nerds.lookout.R
import casa.nerds.lookout.data.PortForward
import casa.nerds.lookout.ui.components.browserIntent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while a port-forward runs, so the forward goes on when the person
 * leaves the app for the browser or anything else. Each forward has an ongoing notification of
 * its own for as long as it runs: what it leads to, where it listens, a tap that opens it (in
 * the browser when it is an HTTP port, in the app's list otherwise) and Stop. The service ends
 * with the last forward. The forwards themselves live in [LookoutApplication.forwards].
 */
class PortForwardService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val app
    get() = application as LookoutApplication

  private val notifications
    get() = getSystemService(NotificationManager::class.java)

  /** The forwards with a notification on screen, and the one the service is in the foreground with. */
  private var shown = emptySet<Int>()
  private var foreground: Int? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    notifications.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.forwards_title), NotificationManager.IMPORTANCE_LOW))
    // Connections come and go: only a forward started or stopped, or one that leads nowhere, changes what is shown.
    scope.launch { app.forwards.running.map { list -> list.map { it.copy(open = 0, served = 0, problem = it.problem.takeIf { _ -> it.lost }) } }.distinctUntilChanged().combine(app.lock.enabled) { forwards, _ -> forwards }.collect(::show) }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> app.forwards.stop(intent.getIntExtra(EXTRA_ID, 0))
      ACTION_COPY -> app.forwards.running.value.firstOrNull { it.id == intent.getIntExtra(EXTRA_ID, 0) }?.let(::copy)
    }
    show(app.forwards.running.value)
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    // Without the service nothing says a port is open: the forwards end with it.
    app.forwards.stopAll()
    shown.forEach { notifications.cancel(notificationId(it)) }
    super.onDestroy()
  }

  /** Puts the forward's URL, or its address when it is no web page, on the clipboard. */
  private fun copy(forward: PortForward) {
    val text = forward.url ?: forward.address
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(forward.name, text))
  }

  /** One notification per forward of [forwards], the service in the foreground with the oldest; without any, the service ends. */
  private fun show(forwards: List<PortForward>) {
    val first = forwards.firstOrNull()
    if (first == null) {
      // A service started for the foreground has to enter it once, even to leave at once.
      if (foreground == null) enterForeground(PLACEHOLDER, placeholder())
      stopForeground(STOP_FOREGROUND_REMOVE)
      foreground = null
      shown.forEach { notifications.cancel(notificationId(it)) }
      shown = emptySet()
      stopSelf()
      return
    }
    if (foreground != first.id) {
      enterForeground(notificationId(first.id), notification(first))
      foreground = first.id
    } else {
      notifications.notify(notificationId(first.id), notification(first))
    }
    forwards.drop(1).forEach { notifications.notify(notificationId(it.id), notification(it)) }
    val now = forwards.map { it.id }.toSet()
    (shown - now).forEach { notifications.cancel(notificationId(it)) }
    shown = now
  }

  private fun enterForeground(id: Int, notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(id, notification)
  }

  private fun builder(): Notification.Builder =
    Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mark).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_SERVICE).apply {
      // Shown at once: a port that is open is said without the ten seconds Android may wait.
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    }

  private fun placeholder(): Notification = builder().setContentTitle(getString(R.string.forwards_title)).build()

  /** A tap opens the list of forwards; a web port also gets Open in browser, every forward Copy and Stop. */
  private fun notification(forward: PortForward): Notification {
    val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    val stop = Intent(this, PortForwardService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_ID, forward.id)
    val copy = Intent(this, PortForwardService::class.java).setAction(ACTION_COPY).putExtra(EXTRA_ID, forward.id)
    // With the app lock on, no object is named, as on the widget: both are seen without the unlock.
    val unnamed = app.lock.enabled.value
    val cluster = app.clusters.names.value[forward.clusterKey] ?: forward.cluster
    return builder()
      .setContentTitle(if (unnamed) forward.address else getString(R.string.forwards_notify_title, forward.address, forward.name))
      .setContentText(if (unnamed) (if (forward.lost) getString(R.string.forwards_lost_unnamed) else cluster) else forward.problem?.takeIf { forward.lost } ?: getString(R.string.write_target, forward.target.namespace, cluster))
      .setContentIntent(PendingIntent.getActivity(this, requestCode(forward.id, LIST), listIntent(this), immutable))
      .apply {
        forward.url?.let { url ->
          val browse = PendingIntent.getActivity(this@PortForwardService, requestCode(forward.id, BROWSE), browserIntent(url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable)
          addAction(Notification.Action.Builder(null, getString(R.string.forwards_open_browser), browse).build())
        }
      }
      .addAction(Notification.Action.Builder(null, getString(if (forward.url != null) R.string.forwards_copy_url else R.string.forwards_copy_address), PendingIntent.getService(this, requestCode(forward.id, COPY), copy, immutable)).build())
      .addAction(Notification.Action.Builder(null, getString(R.string.forwards_stop), PendingIntent.getService(this, requestCode(forward.id, STOP), stop, immutable)).build())
      .build()
  }

  companion object {
    /** Asks [MainActivity] for the list of the forwards that run. */
    const val ACTION_LIST = "casa.nerds.lookout.action.PORT_FORWARDS"

    private const val ACTION_STOP = "casa.nerds.lookout.action.STOP_PORT_FORWARD"
    private const val ACTION_COPY = "casa.nerds.lookout.action.COPY_PORT_FORWARD"
    private const val EXTRA_ID = "id"
    private const val CHANNEL = "forwards"

    /** Notification ids of the forwards start here, clear of the ones of updates. */
    private const val FIRST_ID = 1000
    private const val PLACEHOLDER = FIRST_ID

    private fun notificationId(forward: Int) = FIRST_ID + forward

    // Each pending intent of a forward needs its own request code, or a later one replaces it.
    private const val LIST = 0
    private const val BROWSE = 1
    private const val STOP = 2
    private const val COPY = 3

    private fun requestCode(forward: Int, intent: Int) = forward * 4 + intent

    private fun listIntent(context: Context): Intent = Intent(context, MainActivity::class.java).setAction(ACTION_LIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** Starts the service for the forwards that run; called from the app in front, right after a forward started. */
    fun start(context: Context) {
      context.startForegroundService(Intent(context, PortForwardService::class.java))
    }
  }
}
