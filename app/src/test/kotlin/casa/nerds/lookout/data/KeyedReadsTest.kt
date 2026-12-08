package casa.nerds.lookout.data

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
    val first = reads.get("a", resource())
    first.refresh(Priority.USER).await()
    advanceTimeBy(IDLE)
    reads.get("b", resource())
    assertEquals(1, reads.size)
    val again = reads.get("a", resource())
    assertNotSame(first, again)
    assertNull(again.state.value.value)
    assertEquals(2, reads.size)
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
}
