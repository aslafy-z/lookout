package casa.nerds.lookout.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.MutableState
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import casa.nerds.lookout.integrations.MetricWindow
import java.time.Duration
import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.util.Locale
import kotlin.math.roundToInt

/** The frame of one chart: its title, the latest value at the end of that line ([warn] puts the warning shape before it), then [content]. */
@Composable
fun ChartCard(title: String, value: String? = null, warn: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
      Row(verticalAlignment = Alignment.Bottom) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (value != null) {
          if (warn) HealthGlyph(Health.WARN, Modifier.padding(end = 8.dp).align(Alignment.CenterVertically))
          Selectable { Text(value, style = MaterialTheme.typography.titleMedium) }
        }
      }
      content()
    }
  }
}

/**
 * A level drawn across a chart: dashed for what is asked for, solid and thin for a ceiling.
 * Without a [value] it is only told in the legend ("no limit"). A [reference] level is what the
 * peak is told against in the line over the chart ("peak 195 m, 5 % of capacity 4 cores"): a
 * machine's capacity, a pod's limit, else its request.
 */
data class ChartLevel(val label: String, val value: Double?, val dashed: Boolean, val reference: Boolean = false)

/**
 * Where a chart's axis ends and which of its levels it reaches: a level within [OFF_SCALE] times
 * the [peak] is drawn and the axis reaches it; one higher would press the line to the floor, so
 * the legend tells it as off scale and the axis keeps to the data. A [ceiling] (100 % of a
 * volume) is always reached, and so is a level under it. A peak of 0 (a series that idles at
 * nothing) gives no room to scale by, so the lowest level stands in for it.
 */
data class ChartScale(val top: Double, val drawn: List<ChartLevel>, val offScale: List<ChartLevel>)

fun chartScale(peak: Double, levels: List<ChartLevel>, ceiling: Double? = null): ChartScale {
  val base = if (peak > 0) peak else levels.mapNotNull { it.value }.filter { it > 0 }.minOrNull() ?: peak
  val (drawn, off) = levels.filter { it.value != null }.partition { level -> level.value!!.let { it <= base * OFF_SCALE || (ceiling != null && it <= ceiling) } }
  val top = (drawn.mapNotNull { it.value } + listOfNotNull(peak, ceiling)).max()
  return ChartScale(top, drawn, off)
}

/** How far above the peak of a window a level may stand and still be drawn. */
const val OFF_SCALE = 2.0

/**
 * One line of a chart, in [color]: `usage` for the first, `usageSoft` for a second one, the warning
 * color for a line past its level. With a [label] the legend names it, with its latest value.
 */
class ChartLine(val points: List<Point>, val color: Color, val label: String? = null)

/** An instant told on a chart: a line across its height, which the legend names with [label]. */
data class ChartMark(val at: Instant, val label: String)

/** Draws a selection across a chart, in time: the panel shows every chart over the window it spans. */
val LocalChartZoom = compositionLocalOf<((Instant, Instant) -> Unit)?> { null }

/**
 * The instant a finger stands on over a chart of the panel, null when none does: every chart
 * of the panel draws it and its card shows its value there in place of the latest one.
 */
val LocalChartCursor = compositionLocalOf<MutableState<Instant?>?> { null }

/**
 * When the charts under it were read: a chart whose data stopped well before that says so, and
 * leaves its room empty from there on. Null where nobody tells it: a chart ends at its newest point.
 */
val LocalChartReadAt = compositionLocalOf<Instant?> { null }

/** The newest point with a value, for what is told as the current one; null when there is none, or when the data had stopped by [readAt] ([MetricWindow.stopped]). */
fun List<Point>.latest(window: MetricWindow, readAt: Instant?): Point? = lastOrNull { !it.value.isNaN() }?.takeIf { window.stopped(it.time, readAt) == null }

/** The point nearest [at], when one stands [within] that of it ([MetricWindow.reach]): in a gap of the series, none. */
fun List<Point>.nearest(at: Instant, within: Duration): Point? =
  minByOrNull { abs(it.time.toEpochMilli() - at.toEpochMilli()) }?.takeIf { abs(it.time.toEpochMilli() - at.toEpochMilli()) <= within.toMillis() }

/** The index in [times] that a screen reader's cursor stands on: the time nearest [at], or the newest without one. */
internal fun scrubStop(times: List<Instant>, at: Instant?): Int =
  if (at == null) times.lastIndex else times.indices.minByOrNull { abs(times[it].toEpochMilli() - at.toEpochMilli()) } ?: times.lastIndex

/**
 * What one gesture on a chart has shown, so that it is taken back however the gesture ends: the
 * cursor of a scrub, the band of a selection. A gesture that showed neither leaves both alone,
 * as another chart may be showing them.
 */
internal class ChartTouch(private val onScrub: (Float?) -> Unit, private val onSelect: (Float?, Float?) -> Unit) {
  private var scrubbed = false
  private var selected = false

  fun scrub(x: Float) {
    scrubbed = true
    onScrub(x)
  }

  fun select(from: Float, to: Float) {
    selected = true
    onSelect(from, to)
  }

  fun clear() {
    if (scrubbed) onScrub(null)
    if (selected) onSelect(null, null)
    scrubbed = false
    selected = false
  }
}

/** Runs [block], then takes back what it showed, also when the gesture is cancelled (a recomposition, the chart leaving). */
internal inline fun <T> ChartTouch.during(block: () -> T): T =
  try {
    block()
  } finally {
    clear()
  }

/** How a gesture on a chart started: sliding sideways from [scrubAt], or nothing of the chart's (a tap, a scroll). */
private class GestureStart(val scrubAt: Float?)

/** Waits for the finger of [down] to slide past [slop]: sideways it is the chart's, up or down the page's. */
private suspend fun AwaitPointerEventScope.awaitStart(down: PointerInputChange, slop: Float): GestureStart {
  while (true) {
    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return GestureStart(null)
    if (!change.pressed) return GestureStart(null)
    val moved = change.position - down.position
    if (abs(moved.y) > slop && abs(moved.y) >= abs(moved.x)) return GestureStart(null)
    if (abs(moved.x) > slop) {
      change.consume()
      return GestureStart(change.position.x)
    }
  }
}

/**
 * What a finger does on a chart, told apart by how it starts. Sliding sideways scrubs: [scrub]
 * follows the finger and gets null when it lifts. Holding still for a long press selects:
 * [select] follows the span from where it was pressed, and [zoom] gets it when the finger
 * lifts. A finger that moves up or down first is left to the page's scroll, and a tap does
 * nothing. A gesture cut short (the chart recomposed or left) takes back what it showed.
 */
suspend fun PointerInputScope.chartGestures(scrub: (Float?) -> Unit, select: (Float?, Float?) -> Unit, zoom: (Float, Float) -> Unit) =
  awaitEachGesture {
    val touch = ChartTouch(scrub, select)
    touch.during {
      val down = awaitFirstDown(requireUnconsumed = false)
      val slop = viewConfiguration.touchSlop
      val hold = viewConfiguration.longPressTimeoutMillis
      // Until the finger moves past the slop or holds for a long press, the gesture is nobody's.
      val start = withTimeoutOrNull(hold) { awaitStart(down, slop) }
      val held = start == null
      when {
        start == null -> touch.select(down.position.x, down.position.x)
        start.scrubAt == null -> return@awaitEachGesture
        else -> touch.scrub(start.scrubAt)
      }
      var last = down.position.x
      while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        if (!change.pressed) break
        change.consume()
        last = change.position.x
        if (held) touch.select(down.position.x, last) else touch.scrub(last)
      }
      touch.clear()
      if (held) zoom(down.position.x, last)
    }
  }

/**
 * Metrics over time inside a [ChartCard]: the peak of [window] against the reference level (or
 * [summary] in its place), a line each placed by its time in the window, and [levels] they are
 * read against, over a value axis in [unit]. Data that stopped is told in the line over it
 * ([LocalChartReadAt]). A level far above the data is told in the legend
 * instead of drawn ([chartScale]). The axis reaches [ceiling] when the values have a known end.
 * A long press reads the first line at that time; a drag from it across the chart selects a
 * span, which [LocalChartZoom] shows. A [mark] tells one instant apart.
 */
@Composable
fun LineChart(title: String, lines: List<ChartLine>, window: MetricWindow, format: (Double) -> String, unit: ChartUnit, levels: List<ChartLevel> = emptyList(), summary: String? = null, ceiling: Double? = null, mark: ChartMark? = null) {
  val drawn = lines.map { line -> line to line.points.filter { !it.value.isNaN() } }
  val all = drawn.filter { it.second.size >= 2 }.flatMap { it.second.map { p -> p.value } }
  val grid = MaterialTheme.colorScheme.outlineVariant
  val levelColor = MaterialTheme.colorScheme.onSurfaceVariant
  val phrase = windowPhrase(window)
  // The instant a finger stands on, shared by the charts of a panel so they all read it.
  val cursor = LocalChartCursor.current ?: remember { mutableStateOf<Instant?>(null) }
  val readAt = LocalChartReadAt.current
  val newest = drawn.flatMap { it.second }.maxOfOrNull { it.time }
  val stopped = window.stopped(newest, readAt)
  // The time the plot spans: the window's end, or its newest point while it follows the clock. Data that stopped leaves its room empty up to when it was read.
  val to = window.end ?: if (stopped != null) readAt else newest
  val from = to?.minus(window.duration)
  // A cursor outside the span (left from another window, or from before a refresh moved it) reads nothing.
  val at = cursor.value?.takeIf { from != null && !it.isBefore(from) && !it.isAfter(to) }
  val reach = window.reach()
  if (all.isEmpty() || from == null) {
    Text(stringResource(R.string.metrics_no_data, phrase), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
  } else {
    val max = all.max()
    val described =
      (drawn.filter { it.second.size >= 2 }.map { (line, points) ->
        stringResource(R.string.metrics_described, listOfNotNull(title, line.label).joinToString(" "), phrase, format(points.first().value), format(points.last().value), format(points.maxOf { it.value }))
      } + levels.map { it.label } + listOfNotNull(mark?.label))
        .joinToString(", ")
    val min = all.min().coerceAtMost(0.0)
    val scale = chartScale(max, levels, ceiling)
    val axis = rememberAxis(scale.top, unit, LINE_HEIGHT)
    val reference = levels.firstOrNull { it.reference && (it.value ?: 0.0) > 0 }
    // A share of the reference is the first line's (what is used, not a cache beside it); none when it has no points.
    val used = drawn.first().second.maxOfOrNull { it.value }
    val peak =
      summary
        ?: reference?.value?.takeIf { used != null }?.let { stringResource(R.string.metrics_peak_of, format(used!!), percent(used * 100 / it), reference.label, window.label) }
        ?: stringResource(R.string.metrics_max, format(max), window.label)
    val told = listOfNotNull(stopped?.let { stringResource(R.string.metrics_stopped, chartInstant(it, from, to, Instant.now()).text()) }, peak).joinToString(" · ")
    val span = (to.toEpochMilli() - from.toEpochMilli()).coerceAtLeast(1).toDouble()
    val zoom = LocalChartZoom.current
    var selected by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var plotWidth by remember { mutableStateOf(1f) }
    val minDrag = with(LocalDensity.current) { MIN_DRAG.toPx() }
    fun timeAt(x: Float): Instant = from.plusMillis(((x - axis.gutter) / (plotWidth - axis.gutter).coerceAtLeast(1f)).coerceIn(0f, 1f).times(span).toLong())
    // The gesture outlives a refresh, which moves the span and the axis: it reads them as they are now.
    val currentTimeAt by rememberUpdatedState<(Float) -> Instant>(::timeAt)
    val currentZoom by rememberUpdatedState(zoom)
    val reading =
      selected?.let { (a, b) ->
        if (abs(b - a) < minDrag) stringResource(R.string.metrics_zoom_hold) else stringResource(R.string.metrics_zoom_to, MetricWindow.between(timeAt(minOf(a, b)), timeAt(maxOf(a, b))).label)
      } ?: at?.let { stringResource(R.string.metrics_at_time, chartInstant(it, from, to, Instant.now()).text()) }
    // A screen reader moves the cursor as a finger does, from point to point of the first line, and hears the instant and the values there.
    val stops = drawn.first { it.second.size >= 2 }.second.map { it.time }.filter { !it.isBefore(from) && !it.isAfter(to) }
    val none = stringResource(R.string.metrics_no_value)
    val heard =
      at?.let { t ->
        val values =
          drawn.filter { it.second.size >= 2 }.joinToString(", ") { (line, points) ->
            listOfNotNull(line.label ?: title, points.nearest(t, reach)?.value?.let(format) ?: none).joinToString(" ")
          }
        "${stringResource(R.string.metrics_at_time, chartInstant(t, from, to, Instant.now()).text())}: $values"
      }
    val latest = stringResource(R.string.metrics_scrub_latest)
    // While a finger is on the chart, the line says the instant read or what letting go will show. That and data that stopped are in the first text color.
    Text(reading ?: told, style = MaterialTheme.typography.labelSmall, color = if (reading != null || stopped != null) MaterialTheme.colorScheme.onSurface else LookoutTheme.colors.textTertiary)
    val band = LookoutTheme.colors.usage
    Canvas(
      Modifier.padding(top = 8.dp)
        .fillMaxWidth()
        .height(LINE_HEIGHT)
        .semantics {
          contentDescription = described
          stateDescription = heard ?: told
          if (stops.size >= 2) {
            val stop = scrubStop(stops, at)
            progressBarRangeInfo = ProgressBarRangeInfo(stop.toFloat(), 0f..stops.lastIndex.toFloat(), steps = stops.size - 2)
            // One point a move, whatever the step asked: with no steps between the ends a reader asks for a twentieth of the range.
            setProgress { value ->
              val next = when {
                value > stop -> stop + 1
                value < stop -> stop - 1
                else -> stop
              }.coerceIn(0, stops.lastIndex)
              if (next != stop || at == null) cursor.value = stops[next]
              next != stop || at == null
            }
          }
          if (at != null) customActions = listOf(CustomAccessibilityAction(latest) { cursor.value = null; true })
        }
        .pointerInput(cursor, minDrag) {
          chartGestures(
            scrub = { x -> cursor.value = x?.let(currentTimeAt) },
            // Where nothing takes a span, holding still selects none.
            select = { a, b -> selected = a?.takeIf { currentZoom != null }?.let { it to (b ?: it) } },
            zoom = { a, b -> currentZoom?.let { if (abs(b - a) >= minDrag) it(currentTimeAt(minOf(a, b)), currentTimeAt(maxOf(a, b))) } },
          )
        }
    ) {
      plotWidth = size.width
      val y = axis.draw(this, grid, min)
      scale.drawn.forEach { level -> level.value?.let { drawLevel(level.dashed, levelColor, y(it), axis.gutter) } }
      val width = size.width - axis.gutter
      fun x(t: Instant) = axis.gutter + (width * ((t.toEpochMilli() - from.toEpochMilli()) / span)).toFloat()
      mark?.takeIf { !it.at.isBefore(from) && !it.at.isAfter(to) }?.let { x(it.at).let { mx -> drawLine(levelColor, Offset(mx, 0f), Offset(mx, size.height), strokeWidth = 1.5.dp.toPx(), pathEffect = markDashes()) } }
      drawn.forEach { (line, points) ->
        if (points.size < 2) return@forEach
        val path = Path()
        points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.time), y(p.value)) else path.lineTo(x(p.time), y(p.value)) }
        drawPath(path, line.color, style = Stroke(width = 2.dp.toPx()))
      }
      at?.let { t -> x(t).let { cx -> drawLine(band, Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1.dp.toPx()) } }
      selected?.let { (a, b) ->
        val left = minOf(a, b).coerceAtLeast(axis.gutter)
        val right = maxOf(a, b).coerceAtMost(size.width)
        val selecting = right - left >= minDrag
        if (selecting) drawRect(band.copy(alpha = BAND_ALPHA), topLeft = Offset(left, 0f), size = Size(right - left, size.height))
        drawLine(band, Offset(left, 0f), Offset(left, size.height), strokeWidth = 1.dp.toPx())
        if (selecting) drawLine(band, Offset(right, 0f), Offset(right, size.height), strokeWidth = 1.dp.toPx())
      }
    }
  }
  // Without a line drawn there is nothing for a legend to name.
  // A line with nothing to draw (a series the store does not have) is not named either.
  val named = if (all.isEmpty() || to == null) emptyList() else drawn.filter { it.first.label != null && it.second.size >= 2 }
  if (named.isNotEmpty() || levels.isNotEmpty() || mark != null) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
      named.forEach { (line, points) ->
        // At the cursor, the value there, or "–" where the line has no point near it.
        val shown = if (at != null) points.nearest(at, reach)?.value?.let(format) ?: "–" else points.latest(window, readAt)?.value?.let(format) ?: "–"
        LegendEntry(listOfNotNull(line.label, shown).joinToString(" ")) { drawLine(line.color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 3.dp.toPx()) }
      }
      // A level off the scale of the lines is named without a sample: no line on the chart stands for it.
      val off = if (all.isEmpty()) emptyList() else chartScale(all.max(), levels, ceiling).offScale
      levels.forEach { level ->
        when {
          level.value == null -> LegendEntry(level.label, null)
          level in off -> LegendEntry(stringResource(R.string.metrics_off_scale, level.label), null)
          else -> LegendEntry(level.label) { drawLevel(level.dashed, levelColor, size.height / 2, 0f) }
        }
      }
      mark?.let { LegendEntry(it.label) { drawLine(levelColor, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), strokeWidth = 1.5.dp.toPx(), pathEffect = markDashes()) } }
    }
  }
}

/** A legend label after a sample of how its line is drawn, when it has one. */
@Composable
private fun LegendEntry(label: String, sample: (DrawScope.() -> Unit)?) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (sample != null) Canvas(Modifier.size(width = 20.dp, height = 8.dp), sample)
    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * A chart on its first read, inside a [ChartCard]: [Reading] in the middle of the room the
 * chart will take, so the card keeps its size when the chart comes.
 */
@Composable
fun ChartReading(text: String) {
  Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(LINE_HEIGHT + READING_EXTRA), contentAlignment = Alignment.Center) { Reading(text) }
}

/** Counts over time inside a [ChartCard], one bar each, the latest at the end, over a value axis. */
@Composable
fun BarChart(bars: List<Double>, described: String) {
  val color = LookoutTheme.colors.usage
  val grid = MaterialTheme.colorScheme.outlineVariant
  val axis = rememberAxis(bars.max(), ChartUnit.COUNT, BAR_HEIGHT)
  Canvas(
    Modifier.padding(top = 8.dp).fillMaxWidth().height(BAR_HEIGHT).semantics {
      contentDescription = described
    }
  ) {
    val y = axis.draw(this, grid, 0.0)
    val slot = (size.width - axis.gutter) / bars.size
    val gap = 2.dp.toPx()
    val base = y(0.0)
    bars.forEachIndexed { i, v ->
      val height = base - y(v)
      if (height > 0) drawRect(color, topLeft = Offset(axis.gutter + i * slot + gap / 2, base - height), size = Size(slot - gap, height))
    }
  }
}

/**
 * A value axis laid out for a chart [height] tall: its gridlines, their labels measured, the
 * [gutter] the labels take on the left, and the [inset] that keeps the top and bottom labels whole.
 */
private class MeasuredAxis(val ticks: List<AxisTick>, val labels: List<TextLayoutResult>, val gutter: Float, val inset: Float, val gap: Float) {
  /** Draws the gridlines and their labels, and gives where a value sits on the plot from [min] up. */
  fun draw(scope: DrawScope, grid: Color, min: Double): (Double) -> Float =
    with(scope) {
      val top = ticks.last().value
      val span = (top - min).takeIf { it > 0 } ?: 1.0
      val bottom = size.height - inset
      val plot = bottom - inset
      val y = { v: Double -> bottom - ((v - min) / span * plot).toFloat() }
      ticks.forEachIndexed { i, tick ->
        val at = y(tick.value)
        drawLine(grid, Offset(gutter, at), Offset(size.width, at), strokeWidth = 1f)
        val label = labels[i]
        drawText(label, topLeft = Offset(gutter - gap - label.size.width, at - label.size.height / 2f))
      }
      y
    }
}

/**
 * The value axis of a chart [height] tall reaching [top] in [unit]: three labels (zero, the middle,
 * the top) where they fit apart at the font size in use, else two.
 */
@Composable
private fun rememberAxis(top: Double, unit: ChartUnit, height: Dp): MeasuredAxis {
  val measurer = rememberTextMeasurer()
  val style = MaterialTheme.typography.labelSmall.copy(color = LookoutTheme.colors.textTertiary)
  val density = LocalDensity.current
  val resources = LocalContext.current.resources
  return remember(top, unit, height, style, density, resources, LocalConfiguration.current) {
    val line = measurer.measure("0", style).size.height.toFloat()
    val gap = with(density) { 8.dp.toPx() }
    val apart = with(density) { 2.dp.toPx() }
    val room = with(density) { height.toPx() } - line
    val ticks = valueAxis(top, unit, if (room >= 2 * (line + apart)) 2 else 1)
    val labels = ticks.map { measurer.measure(it.label.resolve(resources), style) }
    MeasuredAxis(ticks, labels, labels.maxOf { it.size.width } + gap, line / 2, gap)
  }
}

private val LINE_HEIGHT = 80.dp

/** How far a press moves across a chart before it selects a span rather than reads one time. */
private val MIN_DRAG = 12.dp

/** The wash of a span selected on a chart, over its gray lines. */
private const val BAND_ALPHA = 0.16f

private val BAR_HEIGHT = 56.dp

/** What a drawn chart takes besides its plot: the line over it, and its value beside the title. */
private val READING_EXTRA = 20.dp

/** How the line of a [ChartMark] is dashed, finer than a level. */
private fun DrawScope.markDashes() = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))

private fun DrawScope.drawLevel(dashed: Boolean, color: Color, y: Float, from: Float) {
  if (dashed) {
    drawLine(color, Offset(from, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
  } else {
    drawLine(color, Offset(from, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
  }
}

/**
 * [at] read on a chart that spans [from] to [to]: the time of day, "14:32", while the chart
 * stays within one day, and in the words of [clockOf] once it spans several ("yesterday 14:32",
 * "Tue 14:32", "3 Dec 14:32"), since a time alone names several instants on such a chart.
 */
fun chartInstant(at: Instant, from: Instant, to: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): Txt =
  if (from.atZone(zone).toLocalDate() == to.atZone(zone).toLocalDate()) raw(CLOCK.format(at.atZone(zone)))
  else clockOf(at, now, zone, locale)

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** A length of time in the largest unit that keeps it readable: "5 min", "7 h". */
fun span(seconds: Long): String = if (seconds < 3600) "${seconds / 60} min" else "${seconds / 3600} h"

/**
 * CPU in millicores below one core; some use under a millicore reads "< 1 m", not "0 m". From
 * one core on, [whole] puts the number in words.
 */
fun cores(v: Double, whole: (String) -> String): String =
  when {
    v > 0 && v < 0.001 -> "< 1 m"
    v < 1 -> "${(v * 1000).toInt()} m"
    else -> whole("%.2f".format(Locale.ROOT, v))
  }

/** [cores] in the language of the app, as the format of a chart or a card. */
@Composable
fun coresFormat(): (Double) -> String {
  val resources = LocalContext.current.resources
  return remember(resources, LocalConfiguration.current) { { v -> cores(v) { resources.getString(R.string.metrics_cores, it) } } }
}

fun percent(v: Double): String = "${v.roundToInt()} %"

fun celsius(v: Double): String = "${v.roundToInt()} °C"

/** A number of no known unit in three figures: "0.034", "12.5", "1.24 M". */
fun figures(v: Double): String {
  if (!v.isFinite()) return "$v"
  val (size, name) = when {
    abs(v) >= 1e9 -> 1e9 to " G"
    abs(v) >= 1e6 -> 1e6 to " M"
    abs(v) >= 1e3 -> 1e3 to " k"
    else -> 1.0 to ""
  }
  return BigDecimal(v / size).round(MathContext(3)).stripTrailingZeros().toPlainString() + name
}

/** A length of time in its largest unit, in three figures: "0.25 s", "15 min", "20.8 d". */
fun seconds(v: Double): String {
  val (size, name) = when {
    abs(v) >= 86_400 -> 86_400.0 to "d"
    abs(v) >= 3600 -> 3600.0 to "h"
    abs(v) >= 60 -> 60.0 to "min"
    else -> 1.0 to "s"
  }
  return "${figures(v / size)} $name"
}

fun bytesPerSecond(v: Double): String =
  when {
    v >= 1e6 -> "%.1f MB/s".format(Locale.ROOT, v / 1e6)
    v >= 1e3 -> "%.0f kB/s".format(Locale.ROOT, v / 1e3)
    else -> "%.0f B/s".format(Locale.ROOT, v)
  }

/** Memory in binary units, as pod specs write it (Mi, Gi), so a chart and its spec read alike. */
fun bytes(v: Double): String =
  when {
    v >= TIB -> "%.1f TiB".format(Locale.ROOT, v / TIB)
    v >= GIB -> "%.1f GiB".format(Locale.ROOT, v / GIB)
    v >= MIB -> "%.0f MiB".format(Locale.ROOT, v / MIB)
    else -> "%.0f KiB".format(Locale.ROOT, v / 1024)
  }

private const val MIB = 1024.0 * 1024
private const val GIB = MIB * 1024
private const val TIB = GIB * 1024
