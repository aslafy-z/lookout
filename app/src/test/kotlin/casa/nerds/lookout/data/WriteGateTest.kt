package casa.nerds.lookout.data

import casa.nerds.lookout.demo.DemoApi
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WriteGateTest {

  private val proof get() = Unlocked(NOW)

  @Test
  fun letsAChangeThroughOnAWritableClusterWithAFreshProof() = runTest {
    assertEquals("restarted", WriteGate { false }.write(dryRun = false, proof = proof, now = NOW) { "restarted" })
  }

  @Test
  fun refusesBeforeTheActionRunsOnAReadOnlyCluster() = runTest {
    var sent = false
    val error = runCatching { WriteGate { true }.write(dryRun = false, proof = proof, now = NOW) { sent = true } }.exceptionOrNull()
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
    assertEquals(3, gate.write(dryRun = true, proof = null) { 3 })
    readOnly = true
    assertTrue(runCatching { gate.write(dryRun = true, proof = null) { 3 } }.exceptionOrNull() is ReadOnlyException)
  }

  @Test
  fun refusesEveryActionOnTheDemoWhateverTheSwitchSays() = runTest {
    var sent = false
    val error = runCatching { WriteGate(demo = true) { false }.write(dryRun = false, proof = proof, now = NOW) { sent = true } }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(DemoApi.READ_ONLY.en(), error!!.en())
    assertFalse(sent)
  }

  @Test
  fun theDemoAnswersADryRunAndPlaysAChangeOnlyOnTheDayOfAStory() = runTest {
    assertEquals(3, WriteGate(demo = true) { true }.write(dryRun = true, proof = null) { 3 })
    var story = false
    val gate = WriteGate(demo = true, plays = { story }) { false }
    assertTrue(runCatching { gate.write(dryRun = false, proof = proof, now = NOW) { 4 } }.exceptionOrNull() is ReadOnlyException)
    story = true
    // Played, and still only behind the unlock.
    assertTrue(runCatching { gate.write(dryRun = false, proof = null, now = NOW) { 4 } }.exceptionOrNull() is NotUnlockedException)
    assertEquals(4, gate.write(dryRun = false, proof = proof, now = NOW) { 4 })
  }

  @Test
  fun aChangeIsSentOnlyWithAFreshUnlockAndADryRunNeedsNone() = runTest {
    val gate = WriteGate { false }
    var sent = 0
    gate.write(dryRun = true, proof = null) { sent++ }
    assertEquals(1, sent)
    val error = runCatching { gate.write(dryRun = false, proof = null) { sent++ } }.exceptionOrNull()
    assertTrue(error is NotUnlockedException)
    assertTrue(runCatching { gate.confirmed(null) { sent++ } }.exceptionOrNull() is NotUnlockedException)
    assertEquals(1, sent)
    gate.write(dryRun = false, proof = Unlocked(1_000), now = 2_000) { sent++ }
    assertEquals(2, sent)
  }

  @Test
  fun anUnlockProofIsTakenOnceAndGoesStale() = runTest {
    val gate = WriteGate { false }
    val once = Unlocked(1_000)
    gate.write(dryRun = false, proof = once, now = 1_500) { }
    assertTrue(runCatching { gate.write(dryRun = false, proof = once, now = 1_600) { } }.exceptionOrNull() is NotUnlockedException)
    assertTrue(runCatching { gate.confirmed(once, now = 1_600) { } }.exceptionOrNull() is NotUnlockedException)
    // Good up to the last millisecond of its minute, not after.
    gate.write(dryRun = false, proof = Unlocked(1_000), now = 1_000 + Unlocked.FRESH_MS) { }
    val stale = Unlocked(1_000)
    assertTrue(runCatching { gate.write(dryRun = false, proof = stale, now = 1_000 + Unlocked.FRESH_MS + 1) { } }.exceptionOrNull() is NotUnlockedException)
    // A clock that went back is no proof either.
    assertTrue(runCatching { gate.write(dryRun = false, proof = Unlocked(1_000), now = 999) { } }.exceptionOrNull() is NotUnlockedException)
  }

  @Test
  fun aReadOnlyClusterRefusesBeforeTheProofIsTaken() = runTest {
    var readOnly = true
    val gate = WriteGate { readOnly }
    var sent = false
    val kept = proof
    assertTrue(runCatching { gate.write(dryRun = false, proof = kept, now = NOW) { sent = true } }.exceptionOrNull() is ReadOnlyException)
    assertTrue(runCatching { gate.write(dryRun = true, proof = null) { sent = true } }.exceptionOrNull() is ReadOnlyException)
    assertFalse(sent)
    // The refusal left the proof untaken: the switch turned off, it still sends once.
    readOnly = false
    gate.write(dryRun = false, proof = kept, now = NOW) { sent = true }
    assertTrue(sent)
  }

  @Test
  fun oneProofCoversEveryRequestOfItsOperationAndNoneAfter() = runTest {
    val gate = WriteGate { false }
    var sent = 0
    var kept: Confirmed? = null
    gate.confirmed(proof, now = NOW) { confirmed ->
      kept = confirmed
      repeat(3) { gate.write(dryRun = false, proof = confirmed) { sent++ } }
      // A step of the operation that is an operation of its own runs within it, with no new proof.
      gate.confirmed(confirmed) { inner -> gate.send(inner).also { sent++ } }
    }
    assertEquals(4, sent)
    val ended = kept!!
    assertTrue(runCatching { gate.write(dryRun = false, proof = ended) { sent++ } }.exceptionOrNull() is NotUnlockedException)
    assertTrue(runCatching { gate.send(ended) }.exceptionOrNull() is NotUnlockedException)
    assertTrue(runCatching { gate.confirmed(ended) { sent++ } }.exceptionOrNull() is NotUnlockedException)
    assertEquals(4, sent)
  }

  @Test
  fun anOperationThatFailsEndsAllTheSame() = runTest {
    val gate = WriteGate { false }
    var kept: Confirmed? = null
    assertTrue(runCatching { gate.confirmed(proof, now = NOW) { kept = it; error("refused") } }.isFailure)
    assertTrue(runCatching { gate.send(kept!!) }.exceptionOrNull() is NotUnlockedException)
  }

  @Test
  fun aClusterTurnedReadOnlyStopsTheNextRequestOfAnOperation() = runTest {
    var readOnly = false
    val gate = WriteGate { readOnly }
    var sent = 0
    val error =
      runCatching {
          gate.confirmed(proof, now = NOW) { confirmed ->
            gate.write(dryRun = false, proof = confirmed) { sent++ }
            readOnly = true
            gate.write(dryRun = false, proof = confirmed) { sent++ }
          }
        }
        .exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(1, sent)
  }

  private companion object {
    const val NOW = 5_000L
  }
}
