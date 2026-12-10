package casa.nerds.lookout.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BatchingTest {

  @Test
  fun aBurstComesAsOneBatch() = runTest {
    val events = flow {
      emit(1)
      emit(2)
      delay(500)
      emit(3)
    }
    assertEquals(listOf(listOf(1, 2), listOf(3)), events.batched(300).toList())
  }

  @Test
  fun aWholeItemEndsItsBatchAtOnceWithWhatCameBefore() = runTest {
    val events = flow {
      emit(1)
      emit(10)
      emit(2)
      delay(500)
      emit(3)
    }
    val times = ArrayList<Long>()
    val batches = ArrayList<List<Int>>()
    events.batched(300) { it >= 10 }.collect {
      times += testScheduler.currentTime
      batches += it
    }
    assertEquals(listOf(listOf(1, 10), listOf(2), listOf(3)), batches)
    assertEquals(0L, times.first())
  }

  @Test
  fun aFailureUpstreamComesThroughTheBatches() = runTest {
    val events =
      flow<Int> {
        emit(1)
        error("stream reset")
      }
    val failure = runCatching { events.batched(300).toList() }.exceptionOrNull()
    assertEquals("stream reset", failure?.message)
  }

  @Test
  fun aStreamThatSaysNothingInTimeFails() = runTest {
    val silent = flow<Int> { awaitCancellation() }
    val failure = runCatching { silent.startingWithin(10_000) { IllegalStateException("nothing in 10 s") }.toList() }.exceptionOrNull()
    assertEquals("nothing in 10 s", failure?.message)
    assertEquals(10_000, testScheduler.currentTime)
  }

  @Test
  fun aStreamThatStartedMayThenStayQuiet() = runTest {
    val seen = mutableListOf<Int>()
    val quiet = flow {
      delay(9_000)
      emit(1)
      awaitCancellation()
    }
    val collecting = launch { quiet.startingWithin(10_000) { IllegalStateException("late") }.collect { seen += it } }
    advanceTimeBy(60_000)
    runCurrent()
    assertEquals(listOf(1), seen)
    assertTrue(collecting.isActive)
    collecting.cancel()
  }
}
