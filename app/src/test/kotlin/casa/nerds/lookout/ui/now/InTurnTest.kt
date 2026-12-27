package casa.nerds.lookout.ui.now

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InTurnTest {

  @Test
  fun aSlowTurnOnOlderListsNeverEndsLast() = runTest {
    var lists = 1
    val shown = mutableListOf<Int>()
    val assess = InTurn(this) {
      val taken = lists
      delay(if (taken == 1) 1_000 else 10)
      shown += taken
    }
    launch { assess() }
    runCurrent()
    lists = 2
    launch { assess() }
    advanceUntilIdle()
    assertEquals(listOf(1, 2), shown)
  }

  @Test
  fun theCallsMadeWhileATurnWaitsShareIt() = runTest {
    var lists = 1
    val shown = mutableListOf<Int>()
    val assess = InTurn(this) {
      val taken = lists
      delay(1_000)
      shown += taken
    }
    launch { assess() }
    runCurrent()
    repeat(5) {
      lists++
      val call = launch { assess() }
      runCurrent()
      call.cancel()
    }
    advanceUntilIdle()
    assertEquals(listOf(1, 6), shown)
    lists++
    assess()
    assertEquals(listOf(1, 6, 7), shown)
  }

  @Test
  fun aTurnIsDoneWhenItsCallIsCancelled() = runTest {
    var done = 0
    val assess = InTurn(this) {
      delay(1_000)
      done++
    }
    val caller = launch { assess() }
    runCurrent()
    caller.cancel()
    advanceUntilIdle()
    assertEquals(1, done)
  }

  @Test
  fun aCallReturnsOnceItsTurnIsOver() = runTest {
    var done = 0
    val assess = InTurn(this) {
      delay(1_000)
      done++
    }
    assess()
    assertEquals(1, done)
  }
}
