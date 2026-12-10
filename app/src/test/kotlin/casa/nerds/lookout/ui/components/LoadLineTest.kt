package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.Wait
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoadLineTest {

  /** What the line showed, and when (virtual ms). */
  private fun TestScope.line(waits: MutableStateFlow<Wait?>): MutableList<Pair<Long, Wait?>> {
    val shown = mutableListOf<Pair<Long, Wait?>>()
    backgroundScope.launch { waits.lineShown(time = testScheduler.timeSource).collect { shown += testScheduler.currentTime to it } }
    runCurrent()
    return shown
  }

  @Test
  fun aPersonSeesItAtOnceForHalfASecondAtLeast() = runTest {
    val waits = MutableStateFlow<Wait?>(null)
    val shown = line(waits)
    waits.value = Wait.PERSON
    runCurrent()
    advanceTimeBy(100)
    waits.value = null
    advanceTimeBy(1_000)
    assertEquals(listOf(0L to Wait.PERSON, 500L to null), shown)
  }

  @Test
  fun anOverdueReadThatAnswersSoonShowsNothing() = runTest {
    val waits = MutableStateFlow<Wait?>(null)
    val shown = line(waits)
    waits.value = Wait.OVERDUE
    advanceTimeBy(400)
    waits.value = null
    advanceTimeBy(1_000)
    assertEquals(emptyList<Pair<Long, Wait?>>(), shown)
  }

  @Test
  fun aSlowOverdueReadShowsAfterHalfASecond() = runTest {
    val waits = MutableStateFlow<Wait?>(null)
    val shown = line(waits)
    waits.value = Wait.OVERDUE
    advanceTimeBy(2_000)
    waits.value = null
    runCurrent()
    assertEquals(listOf(500L to Wait.OVERDUE, 2_000L to null), shown)
  }

  @Test
  fun aPersonDuringTheDelayShowsAtOnce() = runTest {
    val waits = MutableStateFlow<Wait?>(null)
    val shown = line(waits)
    waits.value = Wait.OVERDUE
    advanceTimeBy(200)
    waits.value = Wait.PERSON
    runCurrent()
    assertEquals(listOf(200L to Wait.PERSON), shown)
  }

  @Test
  fun readsInARowMakeOneLine() = runTest {
    val waits = MutableStateFlow<Wait?>(null)
    val shown = line(waits)
    waits.value = Wait.WRITE
    runCurrent()
    advanceTimeBy(100)
    waits.value = null
    runCurrent()
    advanceTimeBy(100)
    waits.value = Wait.OVERDUE
    runCurrent()
    advanceTimeBy(1_000)
    waits.value = null
    runCurrent()
    assertEquals(listOf(0L to Wait.WRITE, 200L to Wait.OVERDUE, 1_200L to null), shown)
  }
}
