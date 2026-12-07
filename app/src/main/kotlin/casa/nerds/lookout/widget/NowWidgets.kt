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
import kotlinx.coroutines.withContext

/**
 * The home-screen widgets of Now. They show the snapshot Now saved, decrypted only to draw them,
 * and are drawn again when the app changes what they show: never on a timer, and never by
 * reading a cluster.
 */
object NowWidgets {
  /** Lets a burst of changes (a snapshot and a snooze) settle into one drawing. */
  private const val SETTLE = 300L

  private fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, NowWidgetReceiver::class.java))

  /** Draws [ids], every widget by default, from what is stored on the phone. An id that is not one of these widgets is left alone. */
  suspend fun draw(app: LookoutApplication, ids: IntArray = ids(app)) {
    val mine = ids(app).toSet()
    if (ids.none { it in mine }) return
    app.clusters.awaitLoaded()
    val manager = AppWidgetManager.getInstance(app)
    val settings = WidgetSettings(app)
    for (id in ids.filter { it in mine }) manager.updateAppWidget(id, NowWidgetViews.of(app, model(app, settings, id), manager.getAppWidgetOptions(id)))
  }

  private suspend fun model(app: LookoutApplication, settings: WidgetSettings, id: Int): NowWidgetModel {
    val chosen = settings.cluster(id)
    val cluster = if (chosen == null) app.clusters.selected.value else app.clusters.clusters.value.firstOrNull { it.key == chosen }
    val snapshot = cluster?.let { app.nowSnapshots.read(it.key) }
    val hidden = app.lock.enabled.value && !settings.namesWhenLocked(id)
    val snoozes = cluster?.let { app.snoozes.all.value[it.key] }.orEmpty()
    return withContext(Dispatchers.Default) { NowWidgetModels.of(cluster, snapshot, snoozes, hidden, System.currentTimeMillis(), app.clusters.clusters.value) }
  }

  /** Draws the widgets again whenever Now saves, a snooze changes, a cluster is put in use or removed, or the app lock turns. */
  suspend fun follow(app: LookoutApplication) {
    combine(app.nowSnapshots.changes, app.clusters.clusters, app.clusters.selected, app.lock.enabled, app.snoozes.all) { _, _, _, _, _ -> }
      .collectLatest {
        delay(SETTLE)
        draw(app)
      }
  }
}

/** Receives what the launcher asks of the widgets: a first drawing, a new size, a widget removed. */
class NowWidgetReceiver : AppWidgetProvider() {
  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context, ids)

  // Below Android 12 one layout is sent per size, picked from the size the launcher gives.
  override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context, intArrayOf(id))

  override fun onDeleted(context: Context, ids: IntArray) = WidgetSettings(context).forget(ids)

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
