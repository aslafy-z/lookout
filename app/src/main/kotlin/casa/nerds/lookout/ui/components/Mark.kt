package casa.nerds.lookout.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import casa.nerds.lookout.ui.theme.LookoutTheme

/**
 * The mark in the colors of the theme: a machine (the square) in view, between two square
 * brackets in the Kubernetes color. The geometry is the one of `ic_mark`, on its 24 dp grid.
 */
@Composable
fun Mark(size: Dp, modifier: Modifier = Modifier) {
  val kube = MaterialTheme.colorScheme.primary
  val machine = LookoutTheme.colors.machine
  Canvas(modifier.size(size)) {
    val u = this.size.minDimension / 24f
    val brackets =
      Path().apply {
        moveTo(8 * u, 4.5f * u)
        lineTo(4.5f * u, 4.5f * u)
        lineTo(4.5f * u, 19.5f * u)
        lineTo(8 * u, 19.5f * u)
        moveTo(16 * u, 4.5f * u)
        lineTo(19.5f * u, 4.5f * u)
        lineTo(19.5f * u, 19.5f * u)
        lineTo(16 * u, 19.5f * u)
      }
    drawPath(brackets, kube, style = Stroke(width = 2 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawRoundRect(machine, topLeft = Offset(8.5f * u, 8.5f * u), size = Size(7 * u, 7 * u), cornerRadius = CornerRadius(1.6f * u))
  }
}
