package casa.nerds.lookout.data

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadTogetherTest {
  private fun answers(results: List<Result<String>>) = results.map { it.getOrNull() }

  @Test
  fun aReadThatHangsDoesNotHoldTheOthersBack() = runTest {
    val shown = mutableListOf<Pair<Long, List<String?>>>()
    val reads = listOf(suspend { delay(300); "a" }, suspend { delay(60_000); throw IOException("timeout") }, suspend { delay(15_000); "c" })
    val last = readTogether(reads, 10_000, { currentTime }, again = { true }) { shown += currentTime to answers(it) }
    assertEquals(listOf(10_000L to listOf("a", null, null), 15_000L to listOf("a", null, "c")), shown)
    // The one that hung for a minute is not asked for another.
    assertEquals(60_000L, currentTime)
    assertEquals(listOf("a", null, "c"), answers(last))
  }

  @Test
  fun aReadCutAtOnceIsAskedOnceMoreAndNothingIsShownBeforeTheEnd() = runTest {
    var asked = 0
    val cut = suspend { delay(100); if (asked++ == 0) throw IOException("cut") else "b" }
    val last = readTogether(listOf(suspend { "a" }, cut), 10_000, { currentTime }, again = { it is IOException }) { throw AssertionError("shown") }
    assertEquals(listOf("a", "b"), answers(last))
    assertEquals(200L, currentTime)
  }

  @Test
  fun aRefusalIsNotAskedAgain() = runTest {
    var asked = 0
    val refused = suspend { asked++; throw IllegalStateException("403") }
    val last = readTogether(listOf<suspend () -> String>(refused), 10_000, { currentTime }, again = { it is IOException }) {}
    assertEquals(1, asked)
    assertTrue(last.single().isFailure)
  }
}
