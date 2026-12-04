package casa.nerds.lookout.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import casa.nerds.lookout.R

// Each family is one variable font file; the weight axis is set per declared weight.
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: Int) =
  FontFamily(weights.map { w -> Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) })

/** Headlines and numbers worth a glance. */
val SpaceGrotesk = variable(R.font.space_grotesk, 500, 600, 700)

/** Everything people read. */
val Inter = variable(R.font.inter, 400, 500, 600, 700)

/** Only names, hashes and log lines people might copy. */
val Mono = variable(R.font.jetbrains_mono, 400, 500)

private val base = Typography()

private fun TextStyle.display() = copy(fontFamily = SpaceGrotesk, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.02).em)

private fun TextStyle.text() = copy(fontFamily = Inter)

val Typography =
  Typography(
    displayLarge = base.displayLarge.display(),
    displayMedium = base.displayMedium.display(),
    displaySmall = base.displaySmall.display(),
    headlineLarge = base.headlineLarge.display(),
    headlineMedium = base.headlineMedium.display(),
    headlineSmall = base.headlineSmall.display(),
    titleLarge = base.titleLarge.text(),
    titleMedium = base.titleMedium.text(),
    titleSmall = base.titleSmall.text(),
    bodyLarge = base.bodyLarge.text(),
    bodyMedium = base.bodyMedium.text(),
    bodySmall = base.bodySmall.text(),
    labelLarge = base.labelLarge.text(),
    labelMedium = base.labelMedium.text(),
    labelSmall = base.labelSmall.text(),
  )
