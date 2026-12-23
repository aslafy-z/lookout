package casa.nerds.lookout.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import casa.nerds.lookout.R

// Each family is one variable font file; the weight axis is set per declared weight, and the optical size axis where the file has one.
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: Int, opticalSize: Float? = null) =
  FontFamily(
    weights.map { w ->
      val axes = listOfNotNull(FontVariation.weight(w), opticalSize?.let { FontVariation.Setting("opsz", it) })
      Font(res, FontWeight(w), variationSettings = FontVariation.Settings(*axes.toTypedArray()))
    }
  )

/** Every word Lookout says, at reading sizes. */
val Inter = variable(R.font.inter, 400, 500, 600, opticalSize = 14f)

/** The same face cut for titles. */
private val InterDisplay = variable(R.font.inter, 600, opticalSize = 28f)

/** What the cluster or a machine said: names, values, logs. Mono marks data that can be copied. */
val Mono = variable(R.font.jetbrains_mono, 400, 500, 600)

/** Every sign as it was written: both faces join some (`->`, and `|-` in Mono) into one that nobody typed. */
const val NO_LIGATURES = "'calt' 0, 'liga' 0"

private fun title(size: Int, line: Int) = TextStyle(fontFamily = InterDisplay, fontWeight = FontWeight.SemiBold, fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.01).em, fontFeatureSettings = NO_LIGATURES)

private fun text(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Inter, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, fontFeatureSettings = NO_LIGATURES)

private val pageTitle = title(28, 34)
private val sheetTitle = title(22, 28)

/** Five sizes: 28, 22, 16, 14, 12. The display slots repeat the page title, so no screen but the first ([welcome]) can reach a sixth. */
val Typography =
  Typography(
    displayLarge = pageTitle,
    displayMedium = pageTitle,
    displaySmall = pageTitle,
    headlineLarge = pageTitle,
    headlineMedium = pageTitle,
    headlineSmall = sheetTitle,
    titleLarge = sheetTitle,
    titleMedium = text(16, 22, FontWeight.Medium),
    titleSmall = text(14, 20, FontWeight.SemiBold),
    bodyLarge = text(16, 22),
    bodyMedium = text(14, 20),
    bodySmall = text(12, 16),
    labelLarge = text(14, 20, FontWeight.Medium),
    labelMedium = text(12, 16, FontWeight.Medium),
    labelSmall = text(12, 16, FontWeight.Medium),
  )

/** The one line of the welcome that says what Lookout does. */
val Typography.welcome: TextStyle
  get() = title(40, 46)

/** A number worth a glance (a tile value): the title size with figures of one width, so a value does not shift as it changes. */
val Typography.number: TextStyle
  get() = titleLarge.copy(fontFeatureSettings = "'tnum', $NO_LIGATURES")
