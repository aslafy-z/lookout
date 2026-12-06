package casa.nerds.lookout.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** The corners of a surface, one radius per role: a screen names the role and never a radius. */
object Corners {
  /** A container that stands apart from its page: a card, a banner. */
  val card = RoundedCornerShape(20.dp)

  /** A stat tile. */
  val tile = RoundedCornerShape(16.dp)

  /** A block set inside a card or a row (a log excerpt, a value, a link chip), and the pressed shape of a row. */
  val inset = RoundedCornerShape(12.dp)

  /** A pill: a status label, the cluster pill, a text field. */
  val pill = RoundedCornerShape(50)
}
