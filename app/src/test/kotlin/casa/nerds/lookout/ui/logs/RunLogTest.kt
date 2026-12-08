package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RunLogTest {
  private val missing = "unable to retrieve container logs for containerd://4f1c"

  @Test
  fun thePreviousRunIsAskedOnceMoreAfterTwoSeconds() = runTest {
    val answers = ArrayDeque(listOf(missing, "panic: lost leader\n"))
    assertEquals("panic: lost leader\n", readRunLog(previous = true) { answers.removeFirst() })
    assertEquals(2_000L, currentTime)
    assertEquals(0, answers.size)
  }

  @Test
  fun aPreviousRunStillMissingAfterTheSecondAskIsSaidToBeGone() = runTest {
    var asked = 0
    val e = runCatching { readRunLog(previous = true) { asked++; missing } }.exceptionOrNull()
    assertEquals("This run's log is no longer kept by the kubelet.", (e as TxtException).en())
    assertEquals(2, asked)
  }

  @Test
  fun theCurrentRunIsNotAskedTwice() = runTest {
    var asked = 0
    val e = runCatching { readRunLog(previous = false) { asked++; missing } }.exceptionOrNull()
    assertEquals(TxtException::class, e!!::class)
    assertEquals(1, asked)
    assertEquals(0L, currentTime)
  }

  @Test
  fun aLogReadAtOnceIsNotAskedAgain() = runTest {
    var asked = 0
    assertEquals("started\n", readRunLog(previous = true) { asked++; "started\n" })
    assertEquals(1, asked)
    assertEquals(0L, currentTime)
  }
}
