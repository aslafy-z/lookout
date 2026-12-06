package casa.nerds.lookout.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.ui.theme.LookoutTheme

/** The frame of one chart: its title, the latest value at the end of that line, then [content]. */
@Composable
fun ChartCard(title: String, value: String? = null, content: @Composable ColumnScope.() -> Unit) {
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp)) {
      Row(verticalAlignment = Alignment.Bottom) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = MaterialTheme.typography.titleMedium)
      }
      content()
    }
  }
}

/**
 * A level drawn across a chart: dashed for what is asked for, solid and thin for a ceiling.
 * Without a [value] it is only told in the legend ("no limit").
 */
data class ChartLevel(val label: String, val value: Double?, val dashed: Boolean)

/** One metric over time inside a [ChartCard]: the range, a line, and [levels] it is read against. */
@Composable
fun LineChart(title: String, points: List<Point>, window: String, format: (Double) -> String, levels: List<ChartLevel> = emptyList()) {
  val values = points.map { it.value }.filter { !it.isNaN() }
  val color = MaterialTheme.colorScheme.primary
  val grid = MaterialTheme.colorScheme.outlineVariant
  val levelColor = MaterialTheme.colorScheme.onSurfaceVariant
  if (values.size < 2) {
    Text(stringResource(R.string.metrics_no_data, window), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
  } else {
    val max = values.max()
    val described = (listOf(stringResource(R.string.metrics_described, title, window, format(values.first()), format(values.last()), format(max))) + levels.map { it.label }).joinToString(", ")
    val min = values.min().coerceAtMost(0.0)
    // The axis holds the levels too, so the line reads against them.
    val top = (levels.mapNotNull { it.value } + max).max()
    Text(stringResource(R.string.metrics_max, format(max), window), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
    Canvas(
      Modifier.fillMaxWidth().height(72.dp).padding(top = 6.dp).semantics {
        contentDescription = described
      }
    ) {
      val span = (top - min).takeIf { it > 0 } ?: 1.0
      // A level at the top of the axis keeps its whole stroke.
      val plot = size.height - 2.dp.toPx()
      fun y(v: Double) = size.height - ((v - min) / span * plot).toFloat()
      drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
      levels.forEach { level -> level.value?.let { drawLevel(level.dashed, levelColor, y(it)) } }
      val path = Path()
      values.forEachIndexed { i, v ->
        val x = size.width * i / (values.size - 1)
        if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
      }
      drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
    }
  }
  if (levels.isNotEmpty()) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
      levels.forEach { level ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          if (level.value != null) Canvas(Modifier.size(width = 20.dp, height = 8.dp)) { drawLevel(level.dashed, levelColor, size.height / 2) }
          Text(level.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}

/** Counts over time inside a [ChartCard], one bar each, the latest at the end. */
@Composable
fun BarChart(bars: List<Double>, described: String) {
  val color = MaterialTheme.colorScheme.primary
  val grid = MaterialTheme.colorScheme.outlineVariant
  Canvas(
    Modifier.fillMaxWidth().height(46.dp).padding(top = 6.dp).semantics {
      contentDescription = described
    }
  ) {
    drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
    val top = bars.max().coerceAtLeast(1.0)
    val slot = size.width / bars.size
    val gap = 2.dp.toPx()
    bars.forEachIndexed { i, v ->
      val height = (v / top * size.height).toFloat()
      if (height > 0) drawRect(color, topLeft = Offset(i * slot + gap / 2, size.height - height), size = Size(slot - gap, height))
    }
  }
}

private fun DrawScope.drawLevel(dashed: Boolean, color: Color, y: Float) {
  if (dashed) {
    drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
  } else {
    drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
  }
}

/** A length of time in the largest unit that keeps it readable: "5 min", "7 h". */
fun span(seconds: Long): String = if (seconds < 3600) "${seconds / 60} min" else "${seconds / 3600} h"

fun cores(v: Double): String = if (v < 1) "${(v * 1000).toInt()} m" else "%.2f cores".format(v)

fun bytes(v: Double): String =
  when {
    v >= 1e9 -> "%.1f GB".format(v / 1e9)
    v >= 1e6 -> "%.0f MB".format(v / 1e6)
    else -> "%.0f kB".format(v / 1e3)
  }
