package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowOnScrollTest {

  @Test
  fun aDragThatEndsAwayFromTheNewestLinePausesAFollowedLog() {
    assertTrue(pausesOnDragEnd(follow = true, awayFromNewest = true))
    // At the newest line, or already paused: nothing to do.
    assertFalse(pausesOnDragEnd(follow = true, awayFromNewest = false))
    assertFalse(pausesOnDragEnd(follow = false, awayFromNewest = true))
  }

  @Test
  fun aScrollThatSettlesOnTheNewestLineFollowsALogPausedByScrolling() {
    assertTrue(followsOnSettle(follow = false, cause = PauseCause.SCROLLED, following = true, awayFromNewest = false))
    // Settled short of the newest line: the reader keeps their place.
    assertFalse(followsOnSettle(follow = false, cause = PauseCause.SCROLLED, following = true, awayFromNewest = true))
  }

  @Test
  fun aPauseTheReaderAskedForStaysUntilFollow() {
    assertFalse(followsOnSettle(follow = false, cause = PauseCause.ASKED, following = true, awayFromNewest = false))
    // Paused by something else (a run before, a history): not the scroll's to undo.
    assertFalse(followsOnSettle(follow = false, cause = null, following = true, awayFromNewest = false))
  }

  @Test
  fun aLogThatCannotBeFollowedIsNotFollowedBack() {
    // The previous run, a history: no live to go back to.
    assertFalse(followsOnSettle(follow = false, cause = PauseCause.SCROLLED, following = false, awayFromNewest = false))
    // Followed already.
    assertFalse(followsOnSettle(follow = true, cause = PauseCause.SCROLLED, following = true, awayFromNewest = false))
  }

  @Test
  fun theCauseIsKeptWhilePausedAndClearedOnceFollowed() {
    assertEquals(PauseCause.SCROLLED, pauseCause(PauseCause.SCROLLED, follow = false))
    assertEquals(PauseCause.ASKED, pauseCause(PauseCause.ASKED, follow = false))
    assertNull(pauseCause(PauseCause.SCROLLED, follow = true))
    assertNull(pauseCause(PauseCause.ASKED, follow = true))
  }

  @Test
  fun aJumpToTheOldestLinePausesAFollowedLogAsAScrollDoes() {
    // So a scroll back to the newest line follows it again.
    assertEquals(PauseCause.SCROLLED, pauseOnJump(follow = true, cause = null))
    assertTrue(followsOnSettle(follow = false, cause = pauseOnJump(follow = true, cause = null), following = true, awayFromNewest = false))
    // Paused with Pause: it stays so until Follow.
    assertEquals(PauseCause.ASKED, pauseOnJump(follow = false, cause = PauseCause.ASKED))
    // A previous run or a history: nothing paused.
    assertNull(pauseOnJump(follow = false, cause = null))
  }
}
