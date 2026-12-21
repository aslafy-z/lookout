package casa.nerds.lookout.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabMotionTest {

  private fun near(expected: Pose, actual: Pose) {
    assertEquals(expected.trimEnd, actual.trimEnd, 1e-4f)
    assertEquals(expected.translateY, actual.translateY, 1e-4f)
    assertEquals(expected.rotation, actual.rotation, 1e-4f)
  }

  @Test
  fun everyIconEndsOnItsDrawingAtRest() {
    for (tab in TopLevel.entries) for (part in TabMotion.parts(tab)) near(Pose(), TabMotion.pose(tab, part, 1f))
  }

  @Test
  fun everyIconMovesHalfway() {
    for (tab in TopLevel.entries) {
      assertTrue(tab.name, TabMotion.parts(tab).any { TabMotion.pose(tab, it, 0.4f) != Pose() })
    }
  }

  @Test
  fun nowTraceStartsShownAndEventLinesDrawFromNothing() {
    val start = TabMotion.pose(TopLevel.NOW, "trace", 0f).trimEnd
    assertTrue(start.toString(), start > 0f && start < 0.5f)
    for (part in TabMotion.parts(TopLevel.EVENTS)) assertEquals(0f, TabMotion.pose(TopLevel.EVENTS, part, 0f).trimEnd)
  }

  @Test
  fun eventLinesFillInFromTheTop() {
    val at = 0.3f
    val ends = TabMotion.parts(TopLevel.EVENTS).map { TabMotion.pose(TopLevel.EVENTS, it, at).trimEnd }
    assertTrue(ends.toString(), ends[0] > ends[1] && ends[1] > ends[2])
  }

  @Test
  fun theTopMachineRisesBeforeTheBottomOne() {
    assertTrue(TabMotion.pose(TopLevel.ORBIT, "top", 0.2f).translateY < 0f)
    assertEquals(0f, TabMotion.pose(TopLevel.ORBIT, "bottom", 0.2f).translateY, 0f)
  }

  @Test
  fun theGlassTurnsBothWays() {
    val turns = (0..20).map { TabMotion.pose(TopLevel.SEARCH, "glass", it / 20f).rotation }
    assertTrue(turns.any { it < -1f } && turns.any { it > 1f })
  }
}
