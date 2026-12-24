package casa.nerds.lookout.drain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HoldWhileTest {

  @Test
  fun theProcessorIsHeldForAsLongAsADrainRunsHoweverLongAPodTakes() = runTest {
    val running = MutableStateFlow(false)
    var held = 0
    val job = launch { holdWhile(running, 1_000) { held++ } }
    advanceTimeBy(5_000)
    assertEquals(0, held)
    running.value = true
    runCurrent()
    assertEquals(1, held)
    advanceTimeBy(20_001)
    assertEquals(21, held)
    running.value = false
    runCurrent()
    advanceTimeBy(5_000)
    assertEquals(21, held)
    job.cancel()
  }
}
