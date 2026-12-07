package casa.nerds.lookout.data

import casa.nerds.lookout.demo.DemoApi
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WriteGateTest {

  @Test
  fun letsAnActionThroughOnAWritableCluster() = runTest {
    assertEquals("restarted", WriteGate { false }.pass { "restarted" })
  }

  @Test
  fun refusesBeforeTheActionRunsOnAReadOnlyCluster() = runTest {
    var sent = false
    val error = runCatching { WriteGate { true }.pass { sent = true } }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(ReadOnlyException.MESSAGE.en(), error!!.en())
    assertFalse(sent)
  }

  @Test
  fun asksTheSwitchAtEveryPass() = runTest {
    var readOnly = true
    val gate = WriteGate { readOnly }
    assertTrue(runCatching { gate.check() }.isFailure)
    readOnly = false
    assertEquals(3, gate.pass { 3 })
    readOnly = true
    assertTrue(runCatching { gate.pass { 3 } }.exceptionOrNull() is ReadOnlyException)
  }

  @Test
  fun refusesEveryActionOnTheDemoWhateverTheSwitchSays() = runTest {
    var sent = false
    val error = runCatching { WriteGate(demo = true) { false }.pass { sent = true } }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(DemoApi.READ_ONLY.en(), error!!.en())
    assertFalse(sent)
  }

  @Test
  fun aDeleteIsSentOnlyWithAFreshUnlock() = runTest {
    val gate = WriteGate { false }
    var sent = 0
    // A dry run needs none.
    gate.passUnlocked(dryRun = true, unlocked = null) { sent++ }
    assertEquals(1, sent)
    val error = runCatching { gate.passUnlocked(dryRun = false, unlocked = null) { sent++ } }.exceptionOrNull()
    assertTrue(error is NotUnlockedException)
    assertEquals(1, sent)
    gate.passUnlocked(dryRun = false, unlocked = Unlocked(1_000), now = 2_000) { sent++ }
    assertEquals(2, sent)
  }

  @Test
  fun anUnlockProofIsTakenOnceAndGoesStale() = runTest {
    val gate = WriteGate { false }
    val proof = Unlocked(1_000)
    gate.passUnlocked(dryRun = false, unlocked = proof, now = 1_500) { }
    assertTrue(runCatching { gate.passUnlocked(dryRun = false, unlocked = proof, now = 1_600) { } }.exceptionOrNull() is NotUnlockedException)
    val stale = Unlocked(1_000)
    assertTrue(runCatching { gate.passUnlocked(dryRun = false, unlocked = stale, now = 1_000 + Unlocked.FRESH_MS + 1) { } }.exceptionOrNull() is NotUnlockedException)
  }

  @Test
  fun aReadOnlyClusterRefusesADeleteEvenWithTheUnlock() = runTest {
    var sent = false
    val error = runCatching { WriteGate { true }.passUnlocked(dryRun = false, unlocked = Unlocked(1_000), now = 1_000) { sent = true } }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertFalse(sent)
    assertTrue(runCatching { WriteGate { true }.passUnlocked(dryRun = true, unlocked = null) { sent = true } }.exceptionOrNull() is ReadOnlyException)
    assertFalse(sent)
  }
}
