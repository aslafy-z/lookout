package casa.nerds.lookout.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import casa.nerds.lookout.LookoutApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The home-screen widgets of Now. They show the snapshots Now saved, which [NowRefresh] also
 * saves in the background, decrypted only to draw them; they are drawn again whenever one of
 * those changes, and when what they show does (a snooze, the app lock).
 */
object NowWidgets {
  /** Lets a burst of changes (a snapshot and a snooze) settle into one drawing. */
  private const val SETTLE = 300L

  fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, NowWidgetReceiver::class.java))

  /** One drawing at a time: each reads what is stored once it starts, so the last drawn is the newest. */
  private val drawing = Mutex()

  /** Draws [ids], every widget by default, from what is stored on the phone. An id that is not one of these widgets is left alone. */
  suspend fun draw(app: LookoutApplication, ids: IntArray = ids(app)) {
    val mine = ids(app).toSet()
    if (ids.none { it in mine }) return
    app.clusters.awaitLoaded()
    drawing.withLock { drawNow(app, ids.filter { it in mine }) }
  }

  private suspend fun drawNow(app: LookoutApplication, ids: List<Int>) {
    val manager = AppWidgetManager.getInstance(app)
    val settings = WidgetSettings(app)
    val statuses = ReadStatuses(app)
    for (id in ids) manager.updateAppWidget(id, NowWidgetViews.of(app, model(app, settings, statuses, id), manager.getAppWidgetOptions(id)))
  }

  private suspend fun model(app: LookoutApplication, settings: WidgetSettings, statuses: ReadStatuses, id: Int): NowWidgetModel {
    val stored = app.clusters.clusters.value
    val choice = settings.clusters(id)
    val clusters = choice.resolve(stored, app.clusters.selected.value)
    val hidden = app.lock.enabled.value && !settings.namesWhenLocked(id)
    val now = System.currentTimeMillis()
    val reading = NowRefresh.reading.value
    val reports =
      clusters.map { cluster ->
        val snapshot = app.nowSnapshots.read(cluster.key)
        val snoozes = app.snoozes.all.value[cluster.key].orEmpty()
        val trouble = RefreshSchedule.standing(statuses[cluster.key], snapshot?.savedAt)?.trouble
        withContext(Dispatchers.Default) { NowWidgetModels.report(cluster, snapshot, snoozes, hidden, now, stored, trouble, tagged = clusters.size > 1, name = app.clusters.nameOf(cluster), checking = cluster.key in reading, old = RefreshSchedule.old(snapshot?.savedAt, now, settings.interval), reboots = app.rebooting(cluster)) }
      }
    return NowWidgetModels.of(reports, hidden, chosenGone = choice is WidgetClusters.Chosen && stored.isNotEmpty(), readsOff = settings.interval == RefreshInterval.OFF)
  }

  /**
   * Keeps the widgets current with the app: drawn again whenever a snapshot is saved (by Now or
   * in the background), a snooze changes, a cluster is put in use, renamed or removed, or the app lock
   * turns; and the background read scheduled as the widgets ask.
   */
  suspend fun follow(app: LookoutApplication) {
    NowRefreshJob.sync(app)
    val clusters = combine(app.clusters.clusters, app.clusters.selected, app.clusters.names) { _, _, _ -> }
    combine(app.nowSnapshots.changes, clusters, app.lock.enabled, app.snoozes.all) { _, _, _, _ -> }
      .collectLatest {
        delay(SETTLE)
        draw(app)
      }
  }
}

/** Receives what the launcher asks of the widgets: a first drawing, a new size, a widget placed or removed. */
class NowWidgetReceiver : AppWidgetProvider() {
  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
    NowRefreshJob.sync(context)
    draw(context, ids)
  }

  // Below Android 12 one layout is sent per size, picked from the size the launcher gives.
  override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context, intArrayOf(id))

  /** The first widget placed: its clusters are read soon, not at the end of the first interval. */
  override fun onEnabled(context: Context) = NowRefreshJob.soon(context)

  override fun onDeleted(context: Context, ids: IntArray) {
    WidgetSettings(context).forget(ids)
    NowRefreshJob.sync(context)
  }

  /** The last widget removed: nothing is read in the background any more. */
  override fun onDisabled(context: Context) = NowRefreshJob.sync(context)

  private fun draw(context: Context, ids: IntArray) {
    val app = context.applicationContext as LookoutApplication
    val pending = goAsync()
    app.appScope.launch {
      try {
        NowWidgets.draw(app, ids)
      } finally {
        pending.finish()
      }
    }
  }
}
