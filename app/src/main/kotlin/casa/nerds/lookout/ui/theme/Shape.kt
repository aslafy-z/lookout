package casa.nerds.lookout.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * The corners of a surface, one radius per role: a screen names the role and never a radius.
 * A rectangle is a thing or a control, a pill is a state.
 */
object Corners {
  /** A container that stands apart from its page: a card, a banner, a sheet. */
  val card = RoundedCornerShape(12.dp)

  /** A control (a button, a chip, a field), a block set inside a card or a row (a log excerpt, a value), and the pressed shape of a row. */
  val inset = RoundedCornerShape(8.dp)

  /** A state: a status label, the cluster pill, the dot of a log's source; a placeholder line. */
  val pill = RoundedCornerShape(50)

  /** The page under the finger while Back previews what lies beneath ([BackMotion]): [radius] px, the screen's own corner as it rounds in. */
  fun backPreview(radius: Float): Shape = RoundedCornerShape(radius)
}

/** What Material components draw by themselves: menus, chips and fields as controls, cards, sheets and dialogs as containers. */
internal val MaterialShapes = Shapes(extraSmall = Corners.inset, small = Corners.inset, medium = Corners.card, large = Corners.card, extraLarge = Corners.card)
