package casa.nerds.lookout.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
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

/** One metric over time inside a [ChartCard]: the range and a line. */
@Composable
fun LineChart(title: String, points: List<Point>, window: String, format: (Double) -> String) {
  val values = points.map { it.value }.filter { !it.isNaN() }
  val color = MaterialTheme.colorScheme.primary
  val grid = MaterialTheme.colorScheme.outlineVariant
  if (values.size < 2) {
    Text(stringResource(R.string.metrics_no_data, window), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    return
  }
  val max = values.max()
  val described = stringResource(R.string.metrics_described, title, window, format(values.first()), format(values.last()), format(max))
  val min = values.min().coerceAtMost(0.0)
  Text(stringResource(R.string.metrics_max, format(max), window), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
  Canvas(
    Modifier.fillMaxWidth().height(72.dp).padding(top = 6.dp).semantics {
      contentDescription = described
    }
  ) {
    val span = (max - min).takeIf { it > 0 } ?: 1.0
    drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
    val path = Path()
    values.forEachIndexed { i, v ->
      val x = size.width * i / (values.size - 1)
      val y = size.height - ((v - min) / span * size.height).toFloat()
      if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
  }
}

fun cores(v: Double): String = if (v < 1) "${(v * 1000).toInt()} m" else "%.2f cores".format(v)

fun bytes(v: Double): String =
  when {
    v >= 1e9 -> "%.1f GB".format(v / 1e9)
    v >= 1e6 -> "%.0f MB".format(v / 1e6)
    else -> "%.0f kB".format(v / 1e3)
  }
