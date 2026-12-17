package casa.nerds.lookout.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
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

/**
 * Design study D2 (health glyphs: colors and shapes), on a design branch only: the `design_health`
 * extra picks the option. "0" is main: a gray dot, a gray ring, an amber triangle, a red diamond.
 * "1" a green dot and a blue ring, the triangle and the diamond kept. "2" one shape: a dot in
 * green, amber or red, a blue ring for what is under way. "3" a circle for every state with its
 * mark inside, as Material's status icons: a check, "!", "×", and a blue ring.
 */
object HealthDesign {
  @Volatile var option: String = "0"

  /** Green and blue of options 1 to 3, light then dark. */
  internal val green = casa.nerds.lookout.ui.theme.DesignHealthGreen
  internal val blue = casa.nerds.lookout.ui.theme.DesignHealthBlue
}

/** The color of the glyph of this state. */
internal fun Health.glyphColor(c: LookoutColors, dark: Boolean = c.healthPending.luminance() > 0.3f): Color =
  when {
    HealthDesign.option != "0" && this == Health.OK -> if (dark) HealthDesign.green.second else HealthDesign.green.first
    HealthDesign.option != "0" && this == Health.PENDING -> if (dark) HealthDesign.blue.second else HealthDesign.blue.first
    else ->
      when (this) {
        Health.OK -> c.glyphOk
        Health.WARN -> c.glyphWarn
        Health.FAIL -> c.glyphFail
        Health.PENDING -> c.healthPending
      }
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
  val page = MaterialTheme.colorScheme.surface
  val dark = page.luminance() < 0.5f
  Canvas(modifier.size(size).then(if (describe) Modifier.semantics { contentDescription = label } else Modifier)) {
    val s = this.size.minDimension
    val color = health.glyphColor(colors, dark)
    when (HealthDesign.option) {
      "2" -> {
        if (health == Health.PENDING) drawCircle(color, radius = s * 0.30f, style = Stroke(width = s * 0.14f)) else drawCircle(color, radius = s * 0.36f)
        return@Canvas
      }
      "3" -> {
        drawMarkedCircle(health, color, page, Offset(s / 2, s / 2), s)
        return@Canvas
      }
    }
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
  when (HealthDesign.option) {
    "2" -> return drawCircle(color, radius = size * 0.36f, center = center)
    "3" -> return drawMarkedCircle(Health.FAIL, color, casa.nerds.lookout.ui.theme.DesignMark, center, size)
  }
  rotate(45f, pivot = center) {
    drawRect(color, topLeft = Offset(center.x - size * 0.32f, center.y - size * 0.32f), size = androidx.compose.ui.geometry.Size(size * 0.64f, size * 0.64f))
  }
}

/** Option 3 of [HealthDesign]: a filled circle of [color] with the state's [mark] inside; under way, a ring. */
private fun DrawScope.drawMarkedCircle(health: Health, color: Color, mark: Color, center: Offset, s: Float) {
  if (health == Health.PENDING) {
    drawCircle(color, radius = s * 0.36f, center = center, style = Stroke(width = s * 0.12f))
    return
  }
  drawCircle(color, radius = s * 0.46f, center = center)
  val o = Offset(center.x - s / 2, center.y - s / 2)
  fun p(x: Float, y: Float) = Offset(o.x + s * x, o.y + s * y)
  val w = s * 0.13f
  when (health) {
    Health.OK ->
      drawPath(Path().apply { moveTo(p(0.29f, 0.52f).x, p(0.29f, 0.52f).y); lineTo(p(0.44f, 0.66f).x, p(0.44f, 0.66f).y); lineTo(p(0.71f, 0.37f).x, p(0.71f, 0.37f).y) }, mark, style = Stroke(width = w, cap = StrokeCap.Round))
    Health.WARN -> {
      drawLine(mark, p(0.5f, 0.27f), p(0.5f, 0.55f), strokeWidth = w, cap = StrokeCap.Round)
      drawCircle(mark, radius = w * 0.65f, center = p(0.5f, 0.73f))
    }
    else -> {
      drawLine(mark, p(0.34f, 0.34f), p(0.66f, 0.66f), strokeWidth = w, cap = StrokeCap.Round)
      drawLine(mark, p(0.66f, 0.34f), p(0.34f, 0.66f), strokeWidth = w, cap = StrokeCap.Round)
    }
  }
}
