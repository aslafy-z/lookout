package casa.nerds.lookout.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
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
  val healthOkContainer: Color,
  val onHealthOkContainer: Color,
  val healthWarnContainer: Color,
  val onHealthWarnContainer: Color,
  val machine: Color,
  val machineContainer: Color,
  val onMachineContainer: Color,
  val textTertiary: Color,
  val series: List<Color>,
)

private val Colors =
  LookoutColors(
    healthOk = HealthOk,
    healthWarn = HealthWarn,
    healthFail = HealthFail,
    healthPending = HealthPending,
    healthOkContainer = HealthOkContainer,
    onHealthOkContainer = HealthOkOnContainer,
    healthWarnContainer = HealthWarnContainer,
    onHealthWarnContainer = HealthWarnOnContainer,
    machine = TalosViolet,
    machineContainer = TalosVioletContainer,
    onMachineContainer = TalosVioletOnContainer,
    textTertiary = TextTertiary,
    series = Series,
  )

private val Scheme =
  darkColorScheme(
    primary = KubeBlue,
    onPrimary = KubeBlueOn,
    primaryContainer = KubeBlueContainer,
    onPrimaryContainer = KubeBlueOnContainer,
    secondary = KubeBlue,
    onSecondary = KubeBlueOn,
    secondaryContainer = KubeBlueContainer,
    onSecondaryContainer = KubeBlueOnContainer,
    tertiary = TalosViolet,
    onTertiary = TalosVioletOn,
    tertiaryContainer = TalosVioletContainer,
    onTertiaryContainer = TalosVioletOnContainer,
    error = HealthFail,
    onError = HealthFailOn,
    errorContainer = HealthFailContainer,
    onErrorContainer = HealthFailOnContainer,
    background = Graphite,
    onBackground = TextPrimary,
    surface = Graphite,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Graphite,
    surfaceContainerLow = SurfaceLow,
    surfaceContainer = SurfaceLow,
    surfaceContainerHigh = SurfaceMid,
    surfaceContainerHighest = SurfaceHigh,
    outline = TextTertiary,
    outlineVariant = Hairline,
  )

private val LocalLookoutColors = staticCompositionLocalOf { Colors }

object LookoutTheme {
  val colors: LookoutColors
    @Composable get() = LocalLookoutColors.current
}

/** Dark only: the app is used at night as much as by day, on ops duty. */
@Composable
fun LookoutTheme(content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalLookoutColors provides Colors) {
    MaterialTheme(colorScheme = Scheme, typography = Typography, content = content)
  }
}
