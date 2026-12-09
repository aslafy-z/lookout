package casa.nerds.lookout.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.LayoutRes
import casa.nerds.lookout.LinkActivity
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.text.resolve
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The sizes a widget is drawn at: from [minWidthDp] by [minHeightDp] on, it lists [rows] items. */
enum class WidgetSize(@param:LayoutRes val layout: Int, val rows: Int, val minWidthDp: Float, val minHeightDp: Float) {
  SMALL(R.layout.widget_small, 1, 0f, 0f),
  MEDIUM(R.layout.widget_medium, 3, 200f, 220f),
  /** The medium widget a row of cells taller: more items, no tiles. */
  TALL(R.layout.widget_medium, 5, 200f, 330f),
  LARGE(R.layout.widget_large, 5, 200f, 400f);

  /** The item rows [layout] holds, shown or not. */
  val layoutRows: Int
    get() = if (layout == R.layout.widget_small) 1 else 5

  companion object {
    /** The largest size that fits [widthDp] by [heightDp]. */
    fun fitting(widthDp: Float, heightDp: Float): WidgetSize = entries.last { widthDp >= it.minWidthDp && heightDp >= it.minHeightDp }
  }
}

/** Puts a [NowWidgetModel] in views, at every size the launcher may give the widget. */
object NowWidgetViews {
  private val ROWS =
    listOf(
      Row(R.id.widget_row_1, R.id.widget_glyph_1, R.id.widget_name_1, R.id.widget_where_1),
      Row(R.id.widget_row_2, R.id.widget_glyph_2, R.id.widget_name_2, R.id.widget_where_2),
      Row(R.id.widget_row_3, R.id.widget_glyph_3, R.id.widget_name_3, R.id.widget_where_3),
      Row(R.id.widget_row_4, R.id.widget_glyph_4, R.id.widget_name_4, R.id.widget_where_4),
      Row(R.id.widget_row_5, R.id.widget_glyph_5, R.id.widget_name_5, R.id.widget_where_5),
    )

  private val TILES =
    listOf(R.id.widget_tile_value_1 to R.id.widget_tile_label_1, R.id.widget_tile_value_2 to R.id.widget_tile_label_2, R.id.widget_tile_value_3 to R.id.widget_tile_label_3)

  private val TILE_BOXES = listOf(R.id.widget_tile_1, R.id.widget_tile_2, R.id.widget_tile_3)

  private data class Row(val row: Int, val glyph: Int, val name: Int, val where: Int)

  /** Android 12 and later pick the layout as the widget is resized; before, the one of the size the launcher gave is sent. */
  fun of(context: Context, model: NowWidgetModel, options: Bundle): RemoteViews =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) RemoteViews(WidgetSize.entries.associate { SizeF(it.minWidthDp, it.minHeightDp) to views(context, model, it) })
    else views(context, model, WidgetSize.fitting(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).toFloat(), options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).toFloat()))

  private fun views(context: Context, model: NowWidgetModel, size: WidgetSize): RemoteViews {
    val views = RemoteViews(context.packageName, size.layout)
    val res = context.resources
    // The launcher may apply these views onto the ones it drew before from the same layout, so
    // every part that comes and goes is set: a row of names must not outlive the app lock.
    listOf(R.id.widget_cluster, R.id.widget_age).forEach { views.setViewVisibility(it, View.VISIBLE) }
    listOf(R.id.widget_caption, R.id.widget_per_cluster, R.id.widget_fail_row, R.id.widget_warn_row).forEach { views.setViewVisibility(it, View.GONE) }
    ROWS.take(size.layoutRows).forEach { views.setViewVisibility(it.row, View.GONE) }
    if (size == WidgetSize.LARGE) TILE_BOXES.forEach { views.setViewVisibility(it, View.VISIBLE) }
    when (model) {
      NowWidgetModel.NoCluster -> {
        views.setViewVisibility(R.id.widget_cluster, View.GONE)
        views.setViewVisibility(R.id.widget_age, View.GONE)
        views.setTextViewText(R.id.widget_headline, res.getString(R.string.now_welcome))
        views.caption(res.getString(R.string.now_no_cluster))
        views.open(context, android.R.id.background, Links.text(LinkTarget.Now))
      }
      is NowWidgetModel.Report -> report(context, views, model, size)
    }
    return views
  }

  private fun report(context: Context, views: RemoteViews, model: NowWidgetModel.Report, size: WidgetSize) {
    val res = context.resources
    val single = model.single
    views.setTextViewText(R.id.widget_cluster, single?.cluster ?: res.getQuantityString(R.plurals.widget_clusters, model.clusters.size, model.clusters.size))
    views.open(context, android.R.id.background, model.link)
    val savedAt = model.savedAt
    if (savedAt == null) views.setViewVisibility(R.id.widget_age, View.GONE) else views.setTextViewText(R.id.widget_age, res.getString(asOfText(single?.trouble), asOf(savedAt)))
    // Several clusters say each one's count, or why it was not read, under the headline.
    if (single == null) {
      views.setViewVisibility(R.id.widget_per_cluster, View.VISIBLE)
      views.setTextViewText(R.id.widget_per_cluster, model.clusters.joinToString(" · ") { clusterLine(res, it) })
    }
    if (!model.read) {
      views.setTextViewText(R.id.widget_headline, res.getString(R.string.widget_not_read))
      single?.trouble?.let { views.caption(res.getString(neverText(it))) }
      if (size == WidgetSize.LARGE) TILE_BOXES.forEach { views.setViewVisibility(it, View.INVISIBLE) }
      return
    }
    views.setTextViewText(R.id.widget_headline, if (model.count == 0) res.getString(if (model.limited) R.string.now_quiet_limited else R.string.now_quiet) else res.getQuantityString(R.plurals.now_need_you, model.count, model.count))
    if (size == WidgetSize.LARGE) {
      if (single != null) tiles(res, views, single.summary ?: NowSummary()) else clusterTiles(res, views, model.clusters)
    }
    if (model.namesHidden) {
      val warn = model.count - model.failing
      if (model.failing > 0) views.count(R.id.widget_fail, res.getQuantityString(R.plurals.widget_failing, model.failing, model.failing))
      if (warn > 0) views.count(R.id.widget_warn, res.getQuantityString(R.plurals.widget_to_look_at, warn, warn))
      return
    }
    // The line of several clusters takes the room of one row.
    val limit = if (single == null && (size == WidgetSize.MEDIUM || size == WidgetSize.TALL)) size.rows - 1 else size.rows
    model.rows(limit).zip(ROWS).forEach { (item, row) ->
      val fail = item.severity == Severity.FAIL
      views.setViewVisibility(row.row, View.VISIBLE)
      views.setImageViewResource(row.glyph, if (fail) R.drawable.widget_glyph_fail else R.drawable.widget_glyph_warn)
      views.setContentDescription(row.glyph, res.getString(if (fail) R.string.health_fail else R.string.health_warn))
      views.setTextViewText(row.name, item.name.resolve(res))
      // The small widget names its worst item and nothing more.
      if (size != WidgetSize.SMALL) views.setTextViewText(row.where, listOfNotNull(item.cluster, item.where.takeIf { it.isNotEmpty() }).joinToString(" · "))
      views.open(context, row.row, item.link)
    }
  }

  /** The age of what a widget shows, with why its one cluster was not read since. */
  private fun asOfText(trouble: ReadTrouble?): Int =
    when (trouble) {
      null -> R.string.widget_as_of
      ReadTrouble.UNREACHABLE -> R.string.widget_as_of_unreachable
      ReadTrouble.SIGN_IN -> R.string.widget_as_of_sign_in
      ReadTrouble.OFFLINE -> R.string.widget_as_of_offline
      ReadTrouble.CREDENTIALS -> R.string.widget_as_of_credentials
      ReadTrouble.CERTIFICATE -> R.string.widget_as_of_certificate
      ReadTrouble.FORBIDDEN -> R.string.widget_as_of_forbidden
    }

  /** Why the one cluster of a widget was never read, as the caption under "not read". */
  private fun neverText(trouble: ReadTrouble): Int =
    when (trouble) {
      ReadTrouble.UNREACHABLE -> R.string.widget_never_unreachable
      ReadTrouble.SIGN_IN -> R.string.widget_never_sign_in
      ReadTrouble.OFFLINE -> R.string.read_offline
      ReadTrouble.CREDENTIALS -> R.string.widget_never_credentials
      ReadTrouble.CERTIFICATE -> R.string.widget_never_certificate
      ReadTrouble.FORBIDDEN -> R.string.read_forbidden
    }

  /** One cluster of several: its count, or why it was not read. */
  private fun clusterLine(res: Resources, c: ClusterReport): String =
    when {
      c.trouble != null -> res.getString(clusterTroubleText(c.trouble), c.cluster)
      c.savedAt == null -> res.getString(R.string.widget_cluster_not_read, c.cluster)
      else -> res.getString(R.string.widget_cluster_count, c.cluster, c.count)
    }

  private fun clusterTroubleText(trouble: ReadTrouble): Int =
    when (trouble) {
      ReadTrouble.UNREACHABLE -> R.string.widget_cluster_unreachable
      ReadTrouble.SIGN_IN -> R.string.widget_cluster_sign_in
      ReadTrouble.OFFLINE -> R.string.widget_cluster_offline
      ReadTrouble.CREDENTIALS -> R.string.widget_cluster_credentials
      ReadTrouble.CERTIFICATE -> R.string.widget_cluster_certificate
      ReadTrouble.FORBIDDEN -> R.string.widget_cluster_forbidden
    }

  /** One tile per cluster, the first three: what needs a person there, under its name. */
  private fun clusterTiles(res: Resources, views: RemoteViews, clusters: List<ClusterReport>) {
    TILES.zip(TILE_BOXES).forEachIndexed { i, (ids, box) ->
      val c = clusters.getOrNull(i) ?: return@forEachIndexed views.setViewVisibility(box, View.INVISIBLE)
      views.setTextViewText(ids.first, if (c.savedAt == null) PENDING else "${c.count}")
      views.setTextViewText(ids.second, if (c.trouble == null) c.cluster else clusterLine(res, c))
    }
  }

  /** The three tiles of Now: nodes, pods, and the alerts firing, or the warnings of the last hour without Alertmanager. */
  private fun tiles(res: Resources, views: RemoteViews, m: NowSummary) {
    val alerts = m.firingAlerts
    val tiles =
      listOf(
        allowed(res, m, NowTile.NODES) { fraction(m.nodesReady, m.nodes) } to res.getQuantityString(R.plurals.now_tile_machines, m.nodes ?: 0),
        allowed(res, m, NowTile.PODS) { fraction(m.podsRunning, m.pods) } to res.getQuantityString(R.plurals.now_tile_pods, m.pods ?: 0),
        if (alerts != null) "$alerts" to res.getQuantityString(R.plurals.now_tile_alerts, alerts)
        else allowed(res, m, NowTile.WARNINGS) { m.warningsLastHour?.toString() ?: PENDING } to res.getQuantityString(R.plurals.now_tile_warnings, m.warningsLastHour ?: 0),
      )
    tiles.zip(TILES).forEach { (tile, ids) ->
      views.setTextViewText(ids.first, tile.first)
      views.setTextViewText(ids.second, tile.second)
    }
  }

  /** A tile's value, or that its list may not be read. */
  private fun allowed(res: Resources, m: NowSummary, tile: NowTile, value: () -> String): String = if (tile in m.refused) res.getString(R.string.now_tile_not_allowed) else value()

  private fun RemoteViews.count(id: Int, text: String) {
    setViewVisibility(rowOf(id), View.VISIBLE)
    setTextViewText(id, text)
  }

  private fun rowOf(id: Int) = if (id == R.id.widget_fail) R.id.widget_fail_row else R.id.widget_warn_row

  private fun RemoteViews.caption(text: String) {
    setViewVisibility(R.id.widget_caption, View.VISIBLE)
    setTextViewText(R.id.widget_caption, text)
  }

  /** A tap on [view] follows [link] through [LinkActivity], so it opens behind the app lock like any link. */
  private fun RemoteViews.open(context: Context, view: Int, link: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link), context, LinkActivity::class.java)
    setOnClickPendingIntent(view, PendingIntent.getActivity(context, link.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
  }

  /**
   * When the snapshot was saved, with its weekday: the widget is not drawn again at midnight, so
   * a bare time would read as today. Past a week the date replaces the weekday.
   */
  private fun asOf(savedAt: Long): String {
    val at = Instant.ofEpochMilli(savedAt)
    val pattern = if (Duration.between(at, Instant.now()) < Duration.ofDays(6)) "EEE HH:mm" else "d MMM HH:mm"
    return DateTimeFormatter.ofPattern(pattern).format(at.atZone(ZoneId.systemDefault()))
  }

  private fun fraction(part: Int?, whole: Int?) = if (part == null || whole == null) PENDING else "$part/$whole"

  /** Shown in a tile that was not read, as on Now. */
  private const val PENDING = "–"
}
