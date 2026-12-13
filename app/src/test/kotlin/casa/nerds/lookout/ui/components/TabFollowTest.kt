package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabFollowTest {
  private val pages = listOf("overview", "resources", "events", "yaml")

  @Test
  fun aPickTwoPagesAwayScrollsOnceAndKeepsThePagesItCrossesToItself() {
    val f = TabFollow("overview")
    assertEquals(2, f.pick("events", pages, current = 0, scrolling = false))
    val run = f.start()
    // The pager crosses Resources: the screen is not told, so it picks nothing new.
    assertNull(f.report("resources"))
    assertNull(f.pick("events", pages, current = 1, scrolling = true))
    f.end(run)
    assertEquals("events", f.report("events"))
    assertNull(f.pick("events", pages, current = 2, scrolling = false))
  }

  @Test
  fun aUserSwipeIsToldAndNeverScrolledBack() {
    val f = TabFollow("overview")
    assertEquals("resources", f.report("resources"))
    assertEquals("events", f.report("events"))
    // The screen's tab catches up a frame late, on a page the swipe already left.
    assertNull(f.pick("resources", pages, current = 2, scrolling = true))
    assertNull(f.pick("events", pages, current = 2, scrolling = false))
  }

  @Test
  fun aScrollReplacedByAnotherKeepsReportsBackUntilTheLastEnds() {
    val f = TabFollow("overview")
    val first = f.start()
    val second = f.start()
    f.end(first)
    assertNull(f.report("yaml"))
    f.end(second)
    assertEquals("yaml", f.report("yaml"))
  }

  @Test
  fun aPickOfATabThePagerDoesNotHoldOrAlreadyShowsScrollsNowhere() {
    val f = TabFollow("overview")
    assertNull(f.pick("metrics", pages, current = 0, scrolling = false))
    assertNull(f.pick("overview", pages, current = 0, scrolling = false))
    assertNull(f.pick("resources", pages, current = 1, scrolling = false))
    assertNull(f.report(null))
  }
}
