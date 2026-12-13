package casa.nerds.lookout.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design study AW1 (first run and the add-cluster wizard), on a design branch only: the values
 * the first run tries beyond the identity of `docs/ui.md`. A display size for the welcome's
 * headline, the larger corners of Material 3 expressive for its hero surfaces, and two gaps over
 * the spacing scale for the air of a first screen.
 */
object FirstRun {
  /** The welcome's headline: the display cut of Inter at 40/46, a sixth size over the five of the scale. */
  val display: TextStyle
    get() = Typography.headlineMedium.copy(fontSize = 40.sp, lineHeight = 46.sp)

  /** A hero surface: the welcome's preview and a source of the wizard, Material 3 expressive's extra-large corner. */
  val hero = RoundedCornerShape(28.dp)

  /** The shape of a step's source tile and a setup card, the large corner of the expressive scale. */
  val tile = RoundedCornerShape(20.dp)

  /** The gap above a welcome's headline and between its parts. */
  val air = 32.dp

  /** The mark on the welcome. */
  val markSize = 56.dp

  /** The swatch of a color in the wizard. */
  val swatch = 40.dp
}
