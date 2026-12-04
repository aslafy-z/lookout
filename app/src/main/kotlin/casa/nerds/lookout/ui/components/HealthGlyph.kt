package casa.nerds.lookout.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.LookoutTheme

enum class Health(val label: String) {
  OK("Healthy"),
  WARN("Warning"),
  FAIL("Failing"),
  PENDING("Waiting"),
}

/** A state drawn as a shape first, color second, so it reads without color vision. */
@Composable
fun HealthGlyph(health: Health, modifier: Modifier = Modifier, size: Dp = 12.dp, describe: Boolean = true) {
  val colors = LookoutTheme.colors
  Canvas(modifier.size(size).then(if (describe) Modifier.semantics { contentDescription = health.label } else Modifier)) {
    val s = this.size.minDimension
    when (health) {
      Health.OK -> drawCircle(colors.healthOk, radius = s * 0.36f)
      Health.PENDING -> drawCircle(colors.healthPending, radius = s * 0.30f, style = Stroke(width = s * 0.14f))
      Health.WARN ->
        drawPath(
          Path().apply {
            moveTo(s * 0.5f, s * 0.1f)
            lineTo(s * 0.93f, s * 0.9f)
            lineTo(s * 0.07f, s * 0.9f)
            close()
          },
          colors.healthWarn,
        )
      Health.FAIL ->
        rotate(45f, pivot = Offset(s / 2, s / 2)) {
          drawRect(colors.healthFail, topLeft = Offset(s * 0.18f, s * 0.18f), size = androidx.compose.ui.geometry.Size(s * 0.64f, s * 0.64f))
        }
    }
  }
}
