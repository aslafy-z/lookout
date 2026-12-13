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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Point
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

/**
 * Metrics over time inside a [ChartCard]: the peak of the window against the reference level
 * (or [summary] in its place), a line each, and [levels] they are read against, over a value
 * axis in [unit]. A level far above the data is told in the legend instead of drawn
 * ([chartScale]). The axis reaches [ceiling] when the values have a known end.
 */
@Composable
fun LineChart(title: String, lines: List<ChartLine>, window: String, format: (Double) -> String, unit: ChartUnit, levels: List<ChartLevel> = emptyList(), summary: String? = null, ceiling: Double? = null) {
  val drawn = lines.map { line -> line to line.points.map { it.value }.filter { !it.isNaN() } }
  val all = drawn.filter { it.second.size >= 2 }.flatMap { it.second }
  val grid = MaterialTheme.colorScheme.outlineVariant
  val levelColor = MaterialTheme.colorScheme.onSurfaceVariant
  if (all.isEmpty()) {
    Text(stringResource(R.string.metrics_no_data, window), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
  } else {
    val max = all.max()
    val described =
      (drawn.filter { it.second.size >= 2 }.map { (line, values) ->
        stringResource(R.string.metrics_described, listOfNotNull(title, line.label).joinToString(" "), window, format(values.first()), format(values.last()), format(values.max()))
      } + levels.map { it.label })
        .joinToString(", ")
    val min = all.min().coerceAtMost(0.0)
    val scale = chartScale(max, levels, ceiling)
    val axis = rememberAxis(scale.top, unit, LINE_HEIGHT)
    val reference = levels.firstOrNull { it.reference && (it.value ?: 0.0) > 0 }
    val peak =
      summary
        ?: reference?.value?.let { stringResource(R.string.metrics_peak_of, format(max), percent(max * 100 / it), reference.label, window) }
        ?: stringResource(R.string.metrics_max, format(max), window)
    Text(peak, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
    Canvas(
      Modifier.padding(top = 8.dp).fillMaxWidth().height(LINE_HEIGHT).semantics {
        contentDescription = described
      }
    ) {
      val y = axis.draw(this, grid, min)
      scale.drawn.forEach { level -> level.value?.let { drawLevel(level.dashed, levelColor, y(it), axis.gutter) } }
      val width = size.width - axis.gutter
      drawn.forEach { (line, values) ->
        if (values.size < 2) return@forEach
        val path = Path()
        values.forEachIndexed { i, v ->
          val x = axis.gutter + width * i / (values.size - 1)
          if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        drawPath(path, line.color, style = Stroke(width = 2.dp.toPx()))
      }
    }
  }
  // Without a line drawn there is nothing for a legend to name.
  val named = if (all.isEmpty()) emptyList() else drawn.filter { it.first.label != null }
  if (named.isNotEmpty() || levels.isNotEmpty()) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
      named.forEach { (line, values) ->
        LegendEntry(listOfNotNull(line.label, values.lastOrNull()?.let(format)).joinToString(" ")) { drawLine(line.color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 3.dp.toPx()) }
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
private val BAR_HEIGHT = 56.dp

/** What a drawn chart takes besides its plot: the line over it, and its value beside the title. */
private val READING_EXTRA = 20.dp

private fun DrawScope.drawLevel(dashed: Boolean, color: Color, y: Float, from: Float) {
  if (dashed) {
    drawLine(color, Offset(from, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
  } else {
    drawLine(color, Offset(from, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
  }
}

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
