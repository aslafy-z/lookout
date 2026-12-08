package casa.nerds.lookout.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Colors with a fixed meaning that Material color roles do not cover. */
@Immutable
data class LookoutColors(
  val healthOk: Color,
  val healthWarn: Color,
  val healthFail: Color,
  val healthPending: Color,
  /** The warn and fail shapes of [casa.nerds.lookout.ui.components.HealthGlyph]. */
  val glyphWarn: Color,
  val glyphFail: Color,
  /** The dot of a healthy row: gray, so only what needs a person carries a hue. */
  val glyphOk: Color,
  /** The fill of a usage bar and the line of a chart; [usageSoft] is the second line of a chart. */
  val usage: Color,
  val usageSoft: Color,
  /** An added line in the diff of a change. */
  val healthOkContainer: Color,
  val onHealthOkContainer: Color,
  val healthWarnContainer: Color,
  val onHealthWarnContainer: Color,
  val machine: Color,
  val textTertiary: Color,
  val series: List<Color>,
)

private fun lookoutColors(p: Palette) =
  LookoutColors(
    healthOk = p.healthOk,
    healthWarn = p.healthWarn,
    healthFail = p.healthFail,
    healthPending = p.textSecondary,
    glyphWarn = p.glyphWarn,
    glyphFail = p.glyphFail,
    glyphOk = p.glyphOk,
    usage = p.usage,
    usageSoft = p.usageSoft,
    healthOkContainer = p.healthOkContainer,
    onHealthOkContainer = p.onHealthOkContainer,
    healthWarnContainer = p.healthWarnContainer,
    onHealthWarnContainer = p.onHealthWarnContainer,
    machine = p.machine,
    textTertiary = p.textTertiary,
    series = p.series,
  )

/**
 * Starts from the Material baseline of the same brightness, which fills the roles the palette
 * leaves alone (scrim). The inverse roles, drawn by a snackbar, come from the [other] palette.
 */
private fun colorScheme(p: Palette, other: Palette, base: ColorScheme) =
  base.copy(
    primary = p.kube,
    surfaceTint = p.kube,
    onPrimary = p.onKube,
    primaryContainer = p.kubeContainer,
    onPrimaryContainer = p.onKubeContainer,
    secondary = p.kube,
    onSecondary = p.onKube,
    secondaryContainer = p.kubeContainer,
    onSecondaryContainer = p.onKubeContainer,
    tertiary = p.machine,
    onTertiary = p.onMachine,
    // No screen fills with the machine hue: what Material would tint with it is a gray container.
    tertiaryContainer = p.surfaceHigh,
    onTertiaryContainer = p.textPrimary,
    error = p.healthFail,
    onError = p.onHealthFail,
    errorContainer = p.healthFailContainer,
    onErrorContainer = p.onHealthFailContainer,
    background = p.background,
    onBackground = p.textPrimary,
    surface = p.background,
    onSurface = p.textPrimary,
    surfaceVariant = p.surfaceHigh,
    onSurfaceVariant = p.textSecondary,
    surfaceContainerLowest = p.surfaceLowest,
    surfaceContainerLow = p.surfaceLow,
    surfaceContainer = p.surfaceLow,
    surfaceContainerHigh = p.surfaceMid,
    surfaceContainerHighest = p.surfaceHigh,
    outline = p.textTertiary,
    outlineVariant = p.hairline,
    inverseSurface = other.surfaceHigh,
    inverseOnSurface = other.textPrimary,
    inversePrimary = other.kube,
  )

internal val DarkColors = lookoutColors(DarkPalette)
internal val LightColors = lookoutColors(LightPalette)
internal val DarkScheme = colorScheme(DarkPalette, LightPalette, darkColorScheme())
internal val LightScheme = colorScheme(LightPalette, DarkPalette, lightColorScheme())

private val LocalLookoutColors = staticCompositionLocalOf { DarkColors }

object LookoutTheme {
  val colors: LookoutColors
    @Composable get() = LocalLookoutColors.current
}

@Composable
fun LookoutTheme(dark: Boolean, content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalLookoutColors provides if (dark) DarkColors else LightColors) {
    MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, typography = Typography, shapes = MaterialShapes, content = content)
  }
}
