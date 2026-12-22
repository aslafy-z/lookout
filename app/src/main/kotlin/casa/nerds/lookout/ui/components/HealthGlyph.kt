package casa.nerds.lookout.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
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

/** The glyph of a state that is not as expected, as a page carries it beside its name. */
val PageHealth.health: Health
  get() =
    when (this) {
      PageHealth.WARN -> Health.WARN
      PageHealth.FAIL -> Health.FAIL
      PageHealth.PENDING -> Health.PENDING
    }

/**
 * A state drawn as a circle with its mark, color second, so it reads without color vision: a
 * check for as expected, "!" for a look, "×" for broken, each filled in its color; a ring for
 * what is under way. One outline for every state, so a row's glyph never changes its shape. It
 * grows with the font, as the text beside it does.
 */
@Composable
fun HealthGlyph(health: Health, modifier: Modifier = Modifier, size: Dp = 12.dp, describe: Boolean = true) {
  val colors = LookoutTheme.colors
  val label = stringResource(health.label)
  val scaled = size * LocalDensity.current.fontScale
  Canvas(modifier.size(scaled).then(if (describe) Modifier.semantics { contentDescription = label } else Modifier)) {
    drawHealth(health, health.glyphColor(colors), colors.glyphMark, Offset(this.size.width / 2, this.size.height / 2), this.size.minDimension)
  }
}

/** The room a [HealthGlyph] of [size] takes at the current font, in a row without one: the names of a list stay in one column. */
@Composable
fun GlyphRoom(size: Dp = 12.dp) = Spacer(Modifier.size(size * LocalDensity.current.fontScale))

/** The fail glyph of a [size] square centred on [center], as [HealthGlyph] draws it, for a glyph drawn among other marks: a red circle, its "×" in [mark]. */
fun DrawScope.drawFailGlyph(color: Color, mark: Color, center: Offset, size: Float) = drawHealth(Health.FAIL, color, mark, center, size)

/** [health] in a [s] square centred on [center]: a filled circle of [color] with its [mark] inside; under way, a ring. */
private fun DrawScope.drawHealth(health: Health, color: Color, mark: Color, center: Offset, s: Float) {
  if (health == Health.PENDING) {
    drawCircle(color, radius = s * 0.36f, center = center, style = Stroke(width = s * 0.12f))
    return
  }
  drawCircle(color, radius = s * 0.46f, center = center)
  fun p(x: Float, y: Float) = Offset(center.x + s * (x - 0.5f), center.y + s * (y - 0.5f))
  val w = s * 0.13f
  when (health) {
    Health.OK -> {
      val a = p(0.29f, 0.52f)
      val b = p(0.44f, 0.66f)
      val c = p(0.71f, 0.37f)
      drawPath(Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y) }, mark, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    Health.WARN -> {
      drawLine(mark, p(0.5f, 0.27f), p(0.5f, 0.55f), strokeWidth = w, cap = StrokeCap.Round)
      drawCircle(mark, radius = w * 0.65f, center = p(0.5f, 0.73f))
    }
    else -> {
      drawLine(mark, p(0.32f, 0.32f), p(0.68f, 0.68f), strokeWidth = w, cap = StrokeCap.Round)
      drawLine(mark, p(0.68f, 0.32f), p(0.32f, 0.68f), strokeWidth = w, cap = StrokeCap.Round)
    }
  }
}
