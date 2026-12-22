package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.components.NoteCard
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Where a note puts its words and its icon: the owner banner and the notes of the Notice system share this card. */
class NoteCardTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val short = "Owned by app music."
  private val long = "Owned by Argo CD app music in the media project. Live edits get reverted on the next sync of the app."

  /** Draws a card of [text], [width] wide, at [fontScale]; returns the height of the first line of its words. */
  private fun show(text: String, tappable: Boolean, width: Dp = 360.dp, fontScale: Float = 1f): Dp {
    var firstLine = 0.dp
    rule.setContent {
      val density = LocalDensity.current
      CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        LookoutTheme(dark = true) {
          firstLine = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
          NoteCard(AnnotatedString(text), if (tappable) Modifier.clickable {} else null, Modifier.width(width).testTag("card")) { Box(it.testTag("icon")) }
        }
      }
    }
    return firstLine
  }

  private fun bounds(tag: String): DpRect = rule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

  private fun words(text: String): DpRect = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()

  private val DpRect.middle: Dp get() = (top + bottom) / 2

  private fun assertNear(expected: Dp, actual: Dp, what: String, within: Dp = 0.5.dp) = assertEquals(what, expected.value, actual.value, within.value)

  private fun oneLineSitsMidway(tappable: Boolean, fontScale: Float) {
    val firstLine = show(short, tappable, fontScale = fontScale)
    val card = bounds("card")
    val text = words(short)
    val icon = bounds("icon")
    assertTrue("one line", text.bottom - text.top < firstLine * 1.5f)
    if (tappable) assertTrue("a 48 dp target", card.bottom - card.top >= 48.dp - 0.5.dp)
    // The words' box can be a fraction of a dp shorter than the line height that places the 16 dp icon.
    assertNear(card.middle, text.middle, "the line in the middle of the card", within = 1.dp)
    assertNear(text.middle, icon.middle, "the icon on the line", within = 1.dp)
  }

  @Test fun oneLineSitsMidwayInATappableCard() = oneLineSitsMidway(tappable = true, fontScale = 1f)

  @Test fun oneLineSitsMidwayInACardThatOpensNothing() = oneLineSitsMidway(tappable = false, fontScale = 1f)

  @Test fun oneLineSitsMidwayAtALargerFontSize() = oneLineSitsMidway(tappable = true, fontScale = 1.5f)

  @Test
  fun theIconStaysOnTheFirstLineOfWordsThatWrap() {
    val firstLine = show(long, tappable = true, width = 200.dp)
    val card = bounds("card")
    val text = words(long)
    val icon = bounds("icon")
    assertTrue("the words wrap", text.bottom - text.top >= firstLine * 2 - 0.5.dp)
    assertNear(card.top + 8.dp, text.top, "the words under the card's padding")
    assertNear(text.top + firstLine / 2, icon.middle, "the icon on the first line")
  }
}
