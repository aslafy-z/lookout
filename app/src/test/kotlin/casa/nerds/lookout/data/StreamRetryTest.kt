package casa.nerds.lookout.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamRetryTest {
  private var now = 0L
  private val retry = StreamRetry(first = 1_000, most = 4_000, steady = 5_000, clock = { now })

  /** How long the wait was after a stream open for [open] ms, null when it never answered. */
  private suspend fun TestScope.waited(open: Long?, failed: Boolean): Long {
    if (open != null) retry.opened()
    now += open ?: 10_000
    val before = currentTime
    retry.again(failed)
    return currentTime - before
  }

  @Test
  fun aStreamThatNeverAnswersWaitsLongerEachTime() = runTest {
    // Each try took 10 s to fail: that is no stream that stayed open.
    assertEquals(listOf(1_000L, 2_000L, 4_000L, 4_000L), List(4) { waited(open = null, failed = true) })
  }

  @Test
  fun aStreamThatStayedOpenStartsTheCountOver() = runTest {
    waited(null, failed = true)
    waited(null, failed = true)
    assertEquals(1_000L, waited(open = 60_000, failed = true))
    assertEquals("closed by the server as every watch is", 0L, waited(open = 60_000, failed = false))
  }

  @Test
  fun aStreamClosedAsSoonAsItOpenedWaitsLikeAFailure() = runTest {
    assertEquals(listOf(1_000L, 2_000L), List(2) { waited(open = 10, failed = false) })
  }
}
