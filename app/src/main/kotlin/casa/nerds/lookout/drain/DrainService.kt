package casa.nerds.lookout.drain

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
import android.os.PowerManager
import casa.nerds.lookout.LinkActivity
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.MainActivity
import casa.nerds.lookout.R
import casa.nerds.lookout.data.EndedDrain
import casa.nerds.lookout.data.RunningDrain
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.widget.NowWidgetModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Calls [hold] as soon as something is [running], then once [every] so many milliseconds until nothing is. */
internal suspend fun holdWhile(running: Flow<Boolean>, every: Long, hold: () -> Unit) =
  running.distinctUntilChanged().collectLatest { runs ->
    while (runs) {
      hold()
      delay(every)
    }
  }

/** The link to the page of the node of this drain; null when its cluster is no longer among the [stored]. */
internal fun EndedDrain.link(stored: List<StoredCluster>): String? =
  stored.firstOrNull { it.key == clusterKey }?.let { Links.text(LinkTarget.Machine(node), it.context, NowWidgetModels.serverToTell(it, stored)) }

/**
 * Keeps the process and the processor awake while a drain runs, so it goes on when the person
 * leaves the app or the screen goes off. Each drain has an ongoing notification with how far it
 * is, a tap that comes back to its sheet, and Stop. The drains themselves run in their sheets and
 * are listed in [LookoutApplication.drains], with the reboots that are followed; the service ends
 * with the last one.
 */
class DrainService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val app
    get() = application as LookoutApplication

  private val notifications
    get() = getSystemService(NotificationManager::class.java)

  private val awake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lookout:drain").apply { setReferenceCounted(false) } }

  /** The drains with a notification on screen, and the one the service is in the foreground with. */
  private var shown = emptySet<Int>()
  private var foreground: Int? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    channel(this)
    scope.launch { combine(app.drains.running, app.lock.enabled) { drains, _ -> drains }.collect(::show) }
    scope.launch { holdWhile(app.drains.running.map { it.isNotEmpty() }, RENEW_MS) { awake.acquire(HELD_MS) } }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) app.drains.stop(intent.getIntExtra(EXTRA_ID, 0))
    show(app.drains.running.value)
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    awake.release()
    shown.forEach { notifications.cancel(RUNNING_ID + it) }
    super.onDestroy()
  }

  /** One notification per drain of [drains], the service in the foreground with the oldest; without any, the service ends. */
  private fun show(drains: List<RunningDrain>) {
    val first = drains.firstOrNull()
    if (first == null) {
      // A service started for the foreground has to enter it once, even to leave at once.
      if (foreground == null) enterForeground(RUNNING_ID, builder(this).setContentTitle(getString(R.string.drains_channel)).build())
      stopForeground(STOP_FOREGROUND_REMOVE)
      foreground = null
      shown.forEach { notifications.cancel(RUNNING_ID + it) }
      shown = emptySet()
      stopSelf()
      return
    }
    if (foreground != first.id) {
      enterForeground(RUNNING_ID + first.id, notification(first))
      foreground = first.id
    } else {
      notifications.notify(RUNNING_ID + first.id, notification(first))
    }
    drains.drop(1).forEach { notifications.notify(RUNNING_ID + it.id, notification(it)) }
    val now = drains.map { it.id }.toSet()
    (shown - now).forEach { notifications.cancel(RUNNING_ID + it) }
    shown = now
  }

  private fun enterForeground(id: Int, notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(id, notification)
  }

  private fun notification(drain: RunningDrain): Notification {
    val progress = drain.progress ?: return rebooting(drain)
    val stop = Intent(this, DrainService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_ID, drain.id)
    return builder(this)
      .setOngoing(true)
      .setCategory(Notification.CATEGORY_PROGRESS)
      .setContentTitle(if (unnamed(this)) getString(R.string.drain_notify_unnamed) else getString(R.string.drain_notify_title, drain.node))
      .setContentText(progress.words.resolve(resources))
      .setSubText(clusterName(this, drain.clusterKey))
      .setProgress(progress.total, progress.gone, false)
      .addAction(Notification.Action.Builder(null, getString(R.string.drain_stop), PendingIntent.getService(this, drain.id, stop, FLAGS)).build())
      .atOnce()
      .build()
  }

  /** A machine on its way back from a reboot: nothing is left to stop. */
  private fun rebooting(reboot: RunningDrain): Notification =
    builder(this)
      .setOngoing(true)
      .setCategory(Notification.CATEGORY_PROGRESS)
      .setContentTitle(if (unnamed(this)) getString(R.string.reboot_notify_unnamed) else getString(R.string.reboot_notify_title, reboot.node))
      .setContentText(getString(R.string.reboot_notify_text))
      .setSubText(clusterName(this, reboot.clusterKey))
      .setProgress(0, 0, true)
      .atOnce()
      .build()

  /** Shown at once: a node being emptied is said without the ten seconds Android may wait. */
  private fun Notification.Builder.atOnce() = apply {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
  }

  companion object {
    private const val ACTION_STOP = "casa.nerds.lookout.action.STOP_DRAIN"
    private const val EXTRA_ID = "id"
    private const val CHANNEL = "drains"
    private const val ENDED_CHANNEL = "drains-ended"

    /** The processor is held awake for three minutes, taken again every minute: a pod may take longer than any fixed time to stop. */
    private const val HELD_MS = 180_000L
    private const val RENEW_MS = 60_000L
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    /** Notification ids of the drains that run start here, and those that ended share one, told apart by their tag; clear of the ones of updates and port-forwards. */
    private const val RUNNING_ID = 100_000
    private const val ENDED_ID = 200_000

    private fun channel(context: Context) =
      context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.drains_channel), NotificationManager.IMPORTANCE_LOW))

    /** A channel of its own for how a drain ended, which sounds: the ones that run change with every pod and stay silent. */
    private fun endedChannel(context: Context) =
      context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(ENDED_CHANNEL, context.getString(R.string.drains_channel_ended), NotificationManager.IMPORTANCE_DEFAULT))

    /** With the app lock on, no notification names an object, as the widget: both are seen without the unlock. */
    private fun unnamed(context: Context): Boolean = (context.applicationContext as LookoutApplication).lock.enabled.value

    private fun clusterName(context: Context, clusterKey: String): String =
      (context.applicationContext as LookoutApplication).clusters.names.value[clusterKey] ?: clusterKey.substringAfter('/')

    /** A tap brings the app back as it was left: on the sheet of the drain. */
    private fun builder(context: Context, channel: String = CHANNEL): Notification.Builder {
      val back = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      return Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_mark).setOnlyAlertOnce(true).setContentIntent(PendingIntent.getActivity(context, 0, back, FLAGS))
    }

    /** Starts the service for the drains that run; called from the app in front, right after a drain started. */
    fun start(context: Context) {
      try {
        context.startForegroundService(Intent(context, DrainService::class.java))
      } catch (_: IllegalStateException) {
        // The app was left in that very moment and Android allows no service any more: the drain goes on as long as the process does.
      }
    }

    /**
     * Says how a drain ended to a person who left the app. A tap comes back to the sheet of the
     * drain, or opens the page of the node once Android ended the process and the sheet with it.
     */
    fun tell(context: Context, ended: EndedDrain) {
      endedChannel(context)
      val unnamed = unnamed(context)
      val body = if (unnamed) context.getString(R.string.drain_ended_unnamed_text) else ended.notice.body?.resolve(context.resources)
      val link = ended.link((context.applicationContext as LookoutApplication).clusters.clusters.value)
      val told =
        builder(context, ENDED_CHANNEL)
          .setAutoCancel(true)
          // The next drain of the node takes the place of this one, and is news.
          .setOnlyAlertOnce(false)
          .setContentTitle(if (unnamed) context.getString(R.string.drain_ended_unnamed) else ended.notice.title.resolve(context.resources))
          .setContentText(body)
          .setStyle(Notification.BigTextStyle().bigText(body))
          .setSubText(clusterName(context, ended.clusterKey))
          .apply { if (link != null) setContentIntent(PendingIntent.getActivity(context, 0, LinkActivity.toNode(context, link, ended.tag), FLAGS)) }
          .build()
      context.getSystemService(NotificationManager::class.java).notify(ended.tag, ENDED_ID, told)
    }

    /** Back in the app, takes away what [tell] said of the drains whose sheet is still open: it says the same. */
    fun clearTold(context: Context) {
      val drains = (context.applicationContext as LookoutApplication).drains
      val manager = context.getSystemService(NotificationManager::class.java)
      manager.activeNotifications.filter { it.id == ENDED_ID && it.tag?.let(drains::sheetOpen) == true }.forEach { manager.cancel(it.tag, it.id) }
    }
  }
}
