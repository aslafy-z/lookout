package casa.nerds.lookout.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.ui.theme.LookoutColors
import casa.nerds.lookout.ui.theme.LookoutTheme

enum class Health(@StringRes val label: Int) {
  OK(R.string.health_ok),
  WARN(R.string.health_warn),
  FAIL(R.string.health_fail),
  PENDING(R.string.health_pending),
}

/** The color of the glyph of this state. */
internal fun Health.glyphColor(c: LookoutColors): Color =
  when (this) {
    Health.OK -> c.glyphOk
    Health.WARN -> c.glyphWarn
    Health.FAIL -> c.glyphFail
    Health.PENDING -> c.healthPending
  }

/** The glyph of a state that is not as expected, as a page's headline carries it. */
val PageHealth.health: Health
  get() =
    when (this) {
      PageHealth.WARN -> Health.WARN
      PageHealth.FAIL -> Health.FAIL
      PageHealth.PENDING -> Health.PENDING
    }

/**
 * A state drawn as a shape first, color second, so it reads without color vision. Only the
 * triangle and the diamond carry a hue: a healthy dot and a pending ring are gray.
 */
@Composable
fun HealthGlyph(health: Health, modifier: Modifier = Modifier, size: Dp = 12.dp, describe: Boolean = true) {
  val colors = LookoutTheme.colors
  val label = stringResource(health.label)
  Canvas(modifier.size(size).then(if (describe) Modifier.semantics { contentDescription = label } else Modifier)) {
    val s = this.size.minDimension
    when (health) {
      Health.OK -> drawCircle(Health.OK.glyphColor(colors), radius = s * 0.36f)
      Health.PENDING -> drawCircle(Health.PENDING.glyphColor(colors), radius = s * 0.30f, style = Stroke(width = s * 0.14f))
      Health.WARN ->
        drawPath(
          Path().apply {
            moveTo(s * 0.5f, s * 0.1f)
            lineTo(s * 0.93f, s * 0.9f)
            lineTo(s * 0.07f, s * 0.9f)
            close()
          },
          Health.WARN.glyphColor(colors),
        )
      Health.FAIL -> drawFailGlyph(Health.FAIL.glyphColor(colors), Offset(s / 2, s / 2), s)
    }
  }
}

/** The fail glyph of a [size] square centred on [center]: a diamond, as [HealthGlyph] draws it, for a glyph drawn among other marks. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFailGlyph(color: Color, center: Offset, size: Float) {
  rotate(45f, pivot = center) {
    drawRect(color, topLeft = Offset(center.x - size * 0.32f, center.y - size * 0.32f), size = androidx.compose.ui.geometry.Size(size * 0.64f, size * 0.64f))
  }
}
