package casa.nerds.lookout.data

import casa.nerds.lookout.text.raw
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeyedReadsTest {
  private var made = 0

  private fun TestScope.clock(): () -> Long = { START + testScheduler.currentTime }

  private fun TestScope.resource(): () -> Resource<String> = {
    made++
    Resource(backgroundScope, FetchQueue(), clock = clock()) { "value" }
  }

  /** A read made while the phone is offline. */
  private fun TestScope.failing(): () -> Resource<String> = {
    Resource(backgroundScope, FetchQueue(), clock = clock()) { throw ReadFailedException(ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("offline"))) }
  }

  @Test
  fun aKeyGivesTheSameReadWhileItIsAskedFor() = runTest {
    val reads = KeyedReads(IDLE, clock())
    val first = reads.get("a", resource())
    advanceTimeBy(IDLE - 1)
    assertSame(first, reads.get("a", resource()))
    assertEquals(1, made)
  }

  @Test
  fun anIdleReadIsDroppedWhenAnotherIsAskedFor() = runTest {
    val reads = KeyedReads(IDLE, clock())
    reads.get("a", resource())
    advanceTimeBy(IDLE)
    reads.get("b", resource())
    assertEquals(1, reads.size)
    val again = reads.get("a", resource())
    assertNull(again.state.value.value)
    assertEquals(2, reads.size)
  }

  @Test
  fun whatIsForgottenIsGoneFromTheReadsKeptAndTheDroppedOnes() = runTest {
    val reads = KeyedReads(IDLE, clock())
    for (key in listOf("talos|a", "helm")) reads.get(key, resource()).refresh(Priority.USER).await()
    advanceTimeBy(IDLE)
    reads.get("talos|b", resource()).refresh(Priority.USER).await()
    reads.forget { it.startsWith("talos|") }
    assertNull(reads.get("talos|a", resource()).last.value.value)
    assertNull(reads.get("talos|b", resource()).last.value.value)
    assertEquals("value", reads.get("helm", resource()).last.value.value)
  }

  @Test
  fun aDroppedReadMadeAgainOpensOnItsLastValueDatedByItsRead() = runTest {
    val reads = KeyedReads(IDLE, clock())
    val first = reads.get("a", resource())
    first.refresh(Priority.USER).await()
    val readAt = first.state.value.fetchedAt
    advanceTimeBy(IDLE)
    reads.get("b", resource())
    val again = reads.get("a", failing())
    assertNotSame(first, again)
    assertEquals("value", again.state.value.value)
    assertEquals(readAt, again.state.value.fetchedAt)
    // Offline, its read fails: what it held stays, with the failure.
    again.refresh(Priority.USER).await()
    assertEquals("value", again.state.value.value)
    assertEquals(FailureKind.OFFLINE, again.state.value.error?.kind)
  }

  @Test
  fun onlyTheLastDroppedReadsKeepTheirValue() = runTest {
    val reads = KeyedReads(IDLE, clock(), held = 1)
    reads.get("a", resource()).refresh(Priority.USER).await()
    reads.get("b", resource()).refresh(Priority.USER).await()
    advanceTimeBy(IDLE)
    reads.get("c", resource())
    // Both were dropped; only one keeps its value.
    assertEquals(1, listOf("a", "b").count { reads.get(it, failing()).state.value.value != null })
  }

  @Test
  fun aClearedCacheOpensNothingOnDroppedReads() = runTest {
    val reads = KeyedReads(IDLE, clock())
    reads.get("a", resource()).refresh(Priority.USER).await()
    advanceTimeBy(IDLE)
    reads.get("b", resource())
    reads.forgetHeld()
    assertNull(reads.get("a", failing()).state.value.value)
  }

  @Test
  fun aReadAskedForLaterOutlivesAnOlderOne() = runTest {
    val reads = KeyedReads(IDLE, clock())
    reads.get("a", resource())
    advanceTimeBy(IDLE / 2)
    val b = reads.get("b", resource())
    advanceTimeBy(IDLE / 2)
    reads.get("c", resource())
    assertEquals(2, reads.size)
    assertSame(b, reads.get("b", resource()))
  }

  @Test
  fun aCollectedReadIsKeptHoweverLong() = runTest {
    val reads = KeyedReads(IDLE, clock())
    val shown = reads.get("a", resource())
    val watcher = launch { shown.state.collect {} }
    runCurrent()
    advanceTimeBy(IDLE * 3)
    reads.get("b", resource())
    assertSame(shown, reads.get("a", resource()))
    watcher.cancel()
  }

  @Test
  fun theIdleTimeStartsWhenTheLastCollectorLeaves() = runTest {
    val reads = KeyedReads(IDLE, clock())
    val shown = reads.get("a", resource())
    val watcher = launch { shown.state.collect {} }
    runCurrent()
    advanceTimeBy(IDLE * 3)
    watcher.cancel()
    runCurrent()
    advanceTimeBy(IDLE - 1)
    reads.get("b", resource())
    assertEquals(2, reads.size)
    advanceTimeBy(IDLE)
    reads.get("c", resource())
    assertEquals(1, reads.size)
  }

  @Test
  fun anIdleReadAskedForItselfKeepsItsValue() = runTest {
    val reads = KeyedReads(IDLE, clock())
    val first = reads.get("a", resource())
    first.refresh(Priority.USER).await()
    advanceTimeBy(IDLE * 2)
    val again = reads.get("a", resource())
    assertSame(first, again)
    assertEquals("value", again.state.value.value)
  }

  @Test
  fun aDroppedReadStillHeldIsReadWhenCollected() = runTest {
    val reads = KeyedReads(IDLE, clock())
    val held = reads.get("a", resource())
    advanceTimeBy(IDLE)
    reads.get("b", resource())
    assertEquals(1, reads.size)
    val watcher = launch { held.state.collect {} }
    runCurrent()
    assertEquals("value", held.state.value.value)
    watcher.cancel()
  }

  @Test
  fun theReadsUnderTheKeysAskedForAreFound() = runTest {
    val reads = KeyedReads(IDLE, clock())
    val node = reads.get("talos|node|10.5.0.2", resource())
    reads.get("talos|node|10.5.0.3", resource())
    assertEquals(listOf<Resource<*>>(node), reads.matching { it.endsWith("|10.5.0.2") })
  }

  private companion object {
    const val START = 1_000_000L
    const val IDLE = 600_000L
  }

  @Test
  fun aKeyThatHoldsSecretsKeepsNothingOnceDropped() = runTest {
    val reads = KeyedReads(IDLE, clock(), holds = { !it.startsWith("helm|") })
    reads.get("helm|payload", resource()).refresh(Priority.USER).await()
    reads.get("ceph|pools", resource()).refresh(Priority.USER).await()
    advanceTimeBy(IDLE)
    reads.get("other", resource())
    assertNull(reads.get("helm|payload", failing()).state.value.value)
    assertEquals("value", reads.get("ceph|pools", failing()).state.value.value)
  }
}
