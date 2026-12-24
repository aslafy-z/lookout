package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.RolloutPhase
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RollbackPlaceTest {

  private val rollback = WriteAction.Rollback("media", "web", "web-1", 2, emptyList(), 1, emptyList())
  private val pause = WriteAction.RolloutPause("media", "web", pause = true)

  private fun rollout(phase: RolloutPhase, settling: Boolean = false) = Rollout(phase, raw(""), 0, 1, settling = settling)

  @Test
  fun rollBackLeavesTheMenuOnlyWhileTheRolloutIsFailed() {
    val failed = rollout(RolloutPhase.FAILED)
    assertTrue(undoes(rollback, failed))
    assertFalse(inMenu(rollback, failed))
    for (other in RolloutPhase.entries - RolloutPhase.FAILED) {
      assertFalse(undoes(rollback, rollout(other)))
      assertTrue(inMenu(rollback, rollout(other)))
    }
    assertTrue(inMenu(rollback, null))
  }

  @Test
  fun rollBackLeavesTheMenuAsSoonAsANewPodFails() {
    val failing = rollout(RolloutPhase.RUNNING).copy(failing = true)
    assertTrue(undoes(rollback, failing))
    assertFalse(inMenu(rollback, failing))
    // A paused Deployment refuses it.
    assertFalse(undoes(rollback, rollout(RolloutPhase.PAUSED).copy(failing = true)))
  }

  @Test
  fun nothingElseLeavesTheMenuForIt() {
    val failed = rollout(RolloutPhase.FAILED)
    assertFalse(undoes(pause, failed))
    assertTrue(inMenu(pause, failed))
    assertEquals(false, inMenu(WriteAction.Restart("Deployment", "media", "web"), failed))
  }
}
