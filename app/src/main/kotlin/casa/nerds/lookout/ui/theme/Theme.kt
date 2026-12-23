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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import casa.nerds.lookout.store.ClusterColor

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
  /** The circle of a healthy row, green, its check drawn in [glyphMark]. */
  val glyphOk: Color,
  /** The mark inside a filled state circle (check, "!", "×"): the page's lightest surface in light, the page in dark. */
  val glyphMark: Color,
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
  /** What cannot be used now, as Material draws a disabled control: the first text color at 38 % on the page. */
  val textDisabled: Color,
  val series: List<Color>,
  /** The colors of a notice per tone ([casa.nerds.lookout.data.Tone]): a fact, what a write answered, a caution, what is blocked. */
  val noticeNeutral: NoticeColors,
  val noticePositive: NoticeColors,
  val noticeCaution: NoticeColors,
  val noticeCritical: NoticeColors,
  /**
   * The faint wash of an error line of a log: the critical notice's wash, a fifth of the way to
   * its edge in dark, where the wash alone vanishes on the log; no further, so the faint gray of
   * the time keeps 4.5:1 on it.
   */
  val logErrorWash: Color,
  /** The light that runs over a skeleton (`surfaceContainerHighest`) behind what is being read again. */
  val sheen: Color,
  /**
   * The sixteen ANSI colors a log line asks for with escape codes ([ansiColors]): black, red,
   * green, yellow, blue, magenta, cyan, white, then their bright half.
   */
  val ansi: List<Color>,
  /** The backgrounds of the same sixteen: a faint wash of each over the log, under text of any of them. */
  val ansiWash: List<Color>,
  /** The cluster colors, in the order of [ClusterColor]: the status bar, the line on the navigation edge, a dot. */
  val clusterFills: List<Color>,
  /** Text and icons on a cluster fill: the status bar's clock and icons. */
  val onClusterFill: Color,
) {
  fun fill(color: ClusterColor): Color = clusterFills[color.ordinal]
}

/**
 * A notice of one tone: a card filled with [container], its title and icon in [content] and
 * its reason in [secondary]; [glyph] is the tone's icon where a notice has no container of its
 * own (inline, a part of a partial result).
 */
@Immutable
data class NoticeColors(val container: Color, val content: Color, val secondary: Color, val glyph: Color)

/**
 * The amber container of a caution notice. In light, the warn container of the palette; in
 * dark, the palette's reads as olive brown beside the red one, so a caution takes a calmer
 * tint: 14 % of the warn glyph over the raised container gray.
 */
private fun cautionContainer(p: Palette): Color = if (p.dark) lerp(p.surfaceMid, p.glyphWarn, CAUTION_DARK) else p.healthWarnContainer

/** The faint wash of an error line of a log: 8 % of the fail glyph over the container gray in light, 12 % in dark, a fifth of the way to a stronger tint there. */
private fun logError(p: Palette): Color {
  val wash = lerp(p.surfaceLow, p.glyphFail, if (p.dark) 0.12f else 0.08f)
  return if (p.dark) lerp(wash, lerp(wash, p.glyphFail, 0.22f), ERROR_WASH_DARK) else wash
}

/** How much of the warn glyph tints a caution notice's container in dark. */
private const val CAUTION_DARK = 0.14f

/**
 * The ANSI colors of a log from the theme, readable on the log in light and dark: the hues are
 * the ones the app already gives a meaning (red the fail color, yellow the warn color, cyan the
 * OK color, green its own green), blue and magenta its two layer hues, and the bright
 * half repeats them. Black and bright black, which a terminal on a dark page shows as a dim gray,
 * are the faintest text; white is the second text, bright white the strongest. The terminal
 * takes them too, black aside.
 */
private fun ansiColors(p: Palette): List<Color> {
  val hues = listOf(p.healthFail, p.ansiGreen, p.healthWarn, p.kube, p.machine, p.healthOk)
  return listOf(p.textTertiary) + hues + p.textSecondary + listOf(p.textTertiary) + hues + p.textPrimary
}

/** How far toward the critical notice's edge an error line's wash goes in dark. */
private const val ERROR_WASH_DARK = 0.2f

/** Material's share of the text color in a disabled control. */
private const val DISABLED = 0.38f

/** How much of an ANSI background shows over the log: faint, so text of any of the sixteen stays readable on it. */
private const val ANSI_WASH = 0.12f

private fun lookoutColors(p: Palette) =
  LookoutColors(
    healthOk = p.healthOk,
    healthWarn = p.healthWarn,
    healthFail = p.healthFail,
    healthPending = p.kube,
    glyphWarn = p.glyphWarn,
    glyphFail = p.glyphFail,
    glyphOk = p.glyphOk,
    glyphMark = if (p.dark) p.background else p.surfaceLowest,
    usage = p.usage,
    usageSoft = p.usageSoft,
    healthOkContainer = p.healthOkContainer,
    onHealthOkContainer = p.onHealthOkContainer,
    healthWarnContainer = p.healthWarnContainer,
    onHealthWarnContainer = p.onHealthWarnContainer,
    machine = p.machine,
    textTertiary = p.textTertiary,
    textDisabled = p.textPrimary.copy(alpha = DISABLED).compositeOver(p.background),
    series = p.series,
    // A fact takes no tint: the raised container gray, the two text colors, a gray icon.
    noticeNeutral = NoticeColors(p.surfaceMid, p.textPrimary, p.textSecondary, p.textSecondary),
    noticePositive = NoticeColors(p.healthOkContainer, p.onHealthOkContainer, p.onHealthOkContainer, p.healthOk),
    noticeCaution = NoticeColors(cautionContainer(p), p.onHealthWarnContainer, p.onHealthWarnContainer, p.glyphWarn),
    noticeCritical = NoticeColors(p.healthFailContainer, p.onHealthFailContainer, p.onHealthFailContainer, p.glyphFail),
    logErrorWash = logError(p),
    sheen = if (p.dark) p.hairline else p.surfaceLow,
    ansi = ansiColors(p),
    ansiWash = ansiColors(p).map { lerp(p.surfaceLowest, it, ANSI_WASH) },
    clusterFills = p.clusterFills,
    onClusterFill = Color.White,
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
