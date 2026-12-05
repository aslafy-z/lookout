package casa.nerds.lookout.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ResourceTest {

  @Test
  fun callersShareOneReadInFlight() = runTest {
    var reads = 0
    val gate = CompletableDeferred<Unit>()
    val resource = Resource(backgroundScope, FetchQueue()) { reads++; gate.await(); "pods" }
    val first = resource.refresh(Priority.VISIBLE)
    runCurrent()
    val second = resource.refresh(Priority.USER)
    assertSame(first, second)
    gate.complete(Unit)
    second.await()
    assertEquals(1, reads)
    assertEquals("pods", resource.state.value.value)
  }

  @Test
  fun aFailedReadKeepsTheLastValue() = runTest {
    var fail = false
    val resource = Resource(backgroundScope, FetchQueue()) { if (fail) error("timeout") else "nodes" }
    resource.refresh(Priority.VISIBLE).await()
    fail = true
    resource.refresh(Priority.USER).await()
    assertEquals("nodes", resource.state.value.value)
    assertEquals("timeout", resource.state.value.error)
  }

  @Test
  fun aTimeoutInsideAReadIsAFailedRead() = runTest {
    val resource = Resource<String>(backgroundScope, FetchQueue()) { withTimeout(10) { awaitCancellation() } }
    val read = resource.refresh(Priority.VISIBLE)
    read.await()
    assertFalse(read.isCancelled)
    assertNotNull(resource.state.value.error)
    assertFalse(resource.state.value.refreshing)
  }

  @Test
  fun itIsReadWhileCollectedAndNotAfter() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }) { ++reads }
    runCurrent()
    assertEquals(0, reads)
    val first = launch { resource.state.collect {} }
    val second = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, reads)
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(2, reads)
    first.cancel()
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(3, reads)
    second.cancel()
    advanceTimeBy(10_000)
    runCurrent()
    assertEquals(3, reads)
  }

  @Test
  fun collectingAgainResumesTheReads() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }) { ++reads }
    val first = launch { resource.state.collect {} }
    runCurrent()
    first.cancel()
    advanceTimeBy(10_000)
    val seen = mutableListOf<Int?>()
    val second = launch { resource.state.collect { seen += it.value } }
    runCurrent()
    assertEquals(2, reads)
    assertEquals(1, seen.first())
    assertEquals(2, seen.last())
    second.cancel()
  }

  @Test
  fun itTellsSinceWhenNobodyCollectsIt() = runTest {
    val resource = Resource(backgroundScope, FetchQueue(), clock = { START + testScheduler.currentTime }) { "pods" }
    assertEquals(START, resource.idleSince)
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    assertNull(resource.idleSince)
    advanceTimeBy(500)
    watcher.cancel()
    runCurrent()
    assertEquals(START + 500, resource.idleSince)
  }

  private companion object {
    const val START = 1_000_000L
  }
}
