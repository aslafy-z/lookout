package casa.nerds.lookout.data

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class ActionNoticesTest {
  @Test
  fun theLastAnswerIsANoteWhenItWorkedAndANoticeWhenItDidNot() {
    assertEquals(Presentation.NOTE, ActionNotices.done(raw("Scaled to 4")).presentation)
    assertEquals(Glyph.SUCCESS, ActionNotices.done(raw("Scaled to 4")).glyph)
    assertEquals(Presentation.NOTE, ActionNotices.info(raw("Draining")).presentation)
    ActionNotices.partial(raw("Drain of node-3 not finished")).let {
      assertEquals(Presentation.INLINE, it.presentation)
      assertEquals(Tone.CAUTION, it.tone)
    }
    assertEquals(Tone.CRITICAL, ActionNotices.failed(raw("Drain failed")).tone)
  }

  @Test
  fun aFailedAnswerIsTitledFailedAndAFactOfThePhoneIsAGrayNote() {
    // "Not done" reads as "not finished yet" beside a sync that runs.
    assertEquals("Failed", ActionNotices.failed(raw("Sync of shop failed")).title.en())
    ActionNotices.info(raw("No browser on this device. Copy the address instead.")).let {
      assertEquals(Presentation.NOTE, it.presentation)
      assertEquals(Tone.NEUTRAL, it.tone)
      assertEquals(Cause.INFO, it.cause)
    }
  }
}
