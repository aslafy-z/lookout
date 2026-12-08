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
  /** The dot of what is as expected. */
  val glyphOk: Color,
  /** The fill of a usage bar and the line of a chart; [usageSoft] is the second line of a chart. */
  val usage: Color,
  val usageSoft: Color,
  /** The fill and the label of a status pill that says as expected, and an added line in the diff of a change. */
  val healthOkContainer: Color,
  val onHealthOkContainer: Color,
  /** The fill and the label of a status pill that says needs a look. */
  val healthWarnContainer: Color,
  val onHealthWarnContainer: Color,
  /** The faint fill of a card that reports a warning, and of one that reports an error or of an error line of a log. */
  val healthWarnSoft: Color,
  val healthFailSoft: Color,
  /** The cyan of the terminal. */
  val cyan: Color,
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
    healthWarnSoft = p.healthWarnSoft,
    healthFailSoft = p.healthFailSoft,
    cyan = p.cyan,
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
