package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Glyph
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

class ActionBarTest {

  @Test
  fun showsEveryButtonThatFits() {
    assertEquals(3, buttonsThatFit(listOf(100, 100, 100), gap = 10, more = 50, max = 320))
    assertEquals(1, buttonsThatFit(listOf(100), gap = 10, more = 50, max = 100))
  }

  @Test
  fun keepsRoomForTheMenuWhenSomeDoNotFit() {
    // Three fit on their own, but not next to the menu the fourth needs.
    assertEquals(2, buttonsThatFit(listOf(100, 100, 100, 100), gap = 10, more = 50, max = 330))
    assertEquals(3, buttonsThatFit(listOf(100, 100, 100, 100), gap = 10, more = 50, max = 380))
  }

  @Test
  fun leavesOnlyTheMenuWhenNoButtonFits() {
    assertEquals(0, buttonsThatFit(listOf(300, 100), gap = 10, more = 50, max = 320))
  }

  @Test
  fun stopsAtTheFirstButtonThatDoesNotFit() {
    // The order of actions holds: a later, narrower button never jumps ahead of a wide one.
    assertEquals(1, buttonsThatFit(listOf(100, 300, 50), gap = 10, more = 50, max = 400))
  }

  @Test
  fun theLastAnswerIsANoteWhenItWorkedAndANoticeWhenItDidNot() {
    assertEquals(Presentation.NOTE, actionNotice("Scaled to 4", failed = false, partial = false, working = false).presentation)
    assertEquals(Glyph.SUCCESS, actionNotice("Scaled to 4", failed = false, partial = false, working = false).glyph)
    assertEquals(Presentation.NOTE, actionNotice("Draining", failed = false, partial = false, working = true).presentation)
    actionNotice("Drain of node-3 not finished", failed = false, partial = true, working = false).let {
      assertEquals(Presentation.INLINE, it.presentation)
      assertEquals(Tone.CAUTION, it.tone)
    }
    assertEquals(Tone.CRITICAL, actionNotice("Drain failed", failed = true, partial = false, working = false).tone)
  }

  @Test
  fun aFailedAnswerIsTitledFailedAndAFactOfThePhoneIsAGrayNote() {
    // "Not done" reads as "not finished yet" beside a sync that runs.
    assertEquals("Failed", actionNotice("Sync of shop failed", failed = true, partial = false, working = false).title.en())
    actionNotice("No browser on this phone. Copy the address instead.", failed = false, partial = false, working = false, aside = true).let {
      assertEquals(Presentation.NOTE, it.presentation)
      assertEquals(Tone.NEUTRAL, it.tone)
      assertEquals(Cause.INFO, it.cause)
    }
  }
}
