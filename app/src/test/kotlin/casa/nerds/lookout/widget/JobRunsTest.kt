package casa.nerds.lookout.widget

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class JobRunsTest {
  @Test
  fun stoppingOneJobLeavesTheRunOfTheOtherJob() = runTest {
    val runs = JobRuns()
    val finished = mutableListOf<Int>()
    val running = mutableSetOf<Int>()
    for (id in listOf(2, 3)) {
      runs.start(backgroundScope, id, { running += id; try { awaitCancellation() } finally { running -= id } }) { finished += id }
    }
    runCurrent()
    assertEquals(setOf(2, 3), running)
    runs.stop(2)
    runCurrent()
    assertEquals(setOf(3), running)
    assertEquals(listOf(2), finished)
    runs.stop(3)
    runCurrent()
    assertEquals(emptySet<Int>(), running)
    assertEquals(listOf(2, 3), finished)
  }

  @Test
  fun aStoppedRunEndingAfterItsJobStartedAgainLeavesTheNewRunStoppable() = runTest {
    val runs = JobRuns()
    val finished = mutableListOf<String>()
    // The first run draws once more after it is stopped, as NowRefresh does.
    runs.start(backgroundScope, 3, { try { awaitCancellation() } finally { withContext(NonCancellable) { delay(1_000) } } }) { finished += "first" }
    runCurrent()
    runs.stop(3)
    runs.start(backgroundScope, 3, { awaitCancellation() }) { finished += "second" }
    advanceTimeBy(1_001)
    assertEquals(listOf("first"), finished)
    runs.stop(3)
    runCurrent()
    assertEquals(listOf("first", "second"), finished)
  }
}
