package casa.nerds.lookout.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTest {
  private var saved = false

  private fun onboarding(done: Boolean = false) = Onboarding(done) { saved = true }

  @Test
  fun aNewInstallSeesItOnceTheClustersAreRead() {
    val o = onboarding()
    assertNull(o.showing.value)
    o.decide(hasClusters = false)
    assertEquals(true, o.showing.value)
    assertFalse(saved)
    o.finish()
    assertEquals(false, o.showing.value)
    assertTrue(saved)
  }

  @Test
  fun anInstallWithClustersSkipsItForGood() {
    val o = onboarding()
    o.decide(hasClusters = true)
    assertEquals(false, o.showing.value)
    assertTrue(saved)
  }

  @Test
  fun onceSeenItStaysAwayEvenWithoutClusters() {
    val o = onboarding(done = true)
    assertEquals(false, o.showing.value)
    o.decide(hasClusters = false)
    assertEquals(false, o.showing.value)
  }

  @Test
  fun settingsReplaysItUntilItIsClosed() {
    val o = onboarding(done = true)
    o.replay()
    assertEquals(true, o.showing.value)
    assertTrue(o.replaying)
    // A late answer about clusters does not close a replay.
    o.decide(hasClusters = true)
    assertEquals(true, o.showing.value)
    o.finish()
    assertEquals(false, o.showing.value)
    assertFalse(o.replaying)
  }
}
