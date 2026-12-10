package casa.nerds.lookout.widget

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.store.StoredCluster
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NowRefreshTest {
  private val lab = StoredCluster("f1", "lab", "https://10.0.0.1:6443", null)
  private val prod = StoredCluster("f2", "prod", "https://10.0.0.2:6443", null)

  @Test
  fun aClusterThatDoesNotAnswerHoldsBackNoOtherRow() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    val saved = mutableListOf<Pair<String, FailureKind?>>()
    // At each drawing: what was being read, and what was saved by then.
    val drawn = mutableListOf<Pair<Set<String>, List<Pair<String, FailureKind?>>>>()
    val run = launch {
      NowRefresh.readEach(
        listOf(lab, prod),
        reading,
        read = { c ->
          // The lab cluster answers nothing until the read times out.
          if (c == lab) delay(60_000).let { FailureKind.NO_ANSWER } else delay(500).let { null }
        },
        save = { c, trouble -> saved += c.key to trouble },
      ) {
        drawn += reading.value to saved.toList()
      }
    }
    advanceTimeBy(1_000)
    assertEquals(listOf(setOf(lab.key) to listOf(prod.key to null)), drawn)
    advanceUntilIdle()
    run.join()
    assertEquals(emptySet<String>() to listOf(prod.key to null, lab.key to FailureKind.NO_ANSWER), drawn[1])
    assertEquals(2, drawn.size)
    assertEquals(emptySet<String>(), reading.value)
  }

  @Test
  fun aRunStoppedOnTheWayDrawsWithNoClusterMarkedAsBeingRead() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    val drawn = mutableListOf<Set<String>>()
    val run = launch { NowRefresh.readEach(listOf(lab, prod), reading, { delay(60_000); null }, { _, _ -> }) { drawn += reading.value } }
    advanceTimeBy(1_000)
    assertEquals(setOf(lab.key, prod.key), reading.value)
    run.cancel()
    run.join()
    assertEquals(emptySet<String>(), reading.value)
    assertEquals(listOf(emptySet<String>()), drawn)
  }

  @Test
  fun aRunStoppedBeforeItsReadsStartLeavesNoClusterMarked() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    // Runs up to its first suspension, the reads launched but not started, then is stopped.
    val run = launch(start = CoroutineStart.UNDISPATCHED) { NowRefresh.readEach(listOf(lab, prod), reading, { delay(60_000); null }, { _, _ -> }) {} }
    run.cancel()
    run.join()
    assertEquals(emptySet<String>(), reading.value)
  }

  @Test
  fun aClusterAnotherRunIsReadingIsLeftToIt() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    val read = mutableListOf<String>()
    val first = launch { NowRefresh.readEach(listOf(lab), reading, { read += it.key; delay(60_000); null }, { _, _ -> }) {} }
    advanceTimeBy(1_000)
    val second = launch { NowRefresh.readEach(listOf(lab, prod), reading, { read += it.key; delay(500); null }, { _, _ -> }) {} }
    advanceTimeBy(1_000)
    second.join()
    // The second run's end leaves the first run's cluster marked.
    assertEquals(listOf(lab.key, prod.key), read)
    assertEquals(setOf(lab.key), reading.value)
    advanceUntilIdle()
    first.join()
    assertEquals(emptySet<String>(), reading.value)
  }

  @Test
  fun aRunLeavesTheMarkOfAClusterItFinishedReadingAndAnotherRunTookAgain() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    val first = launch { NowRefresh.readEach(listOf(lab, prod), reading, { if (it == lab) delay(500).let { null } else delay(60_000).let { null } }, { _, _ -> }) {} }
    advanceTimeBy(1_000)
    // The lab cluster read again by a second run while the first still waits on prod.
    val second = launch { NowRefresh.readEach(listOf(lab), reading, { delay(120_000); null }, { _, _ -> }) {} }
    advanceTimeBy(60_500)
    first.join()
    assertEquals(setOf(lab.key), reading.value)
    advanceUntilIdle()
    second.join()
    assertEquals(emptySet<String>(), reading.value)
  }

  @Test
  fun aDrawingThatFailsLeavesTheOtherReadsToEnd() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    val saved = mutableListOf<String>()
    var draws = 0
    NowRefresh.readEach(listOf(lab, prod), reading, { if (it == lab) delay(500).let { null } else delay(1_000).let { null } }, { c, _ -> saved += c.key }) {
      draws++
      if (draws == 1) throw IllegalStateException("launcher gone")
    }
    assertEquals(listOf(lab.key, prod.key), saved)
    assertEquals(2, draws)
  }

  @Test
  fun aSecondRunStoppedLeavesTheFirstRunsMark() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    val first = launch { NowRefresh.readEach(listOf(lab), reading, { delay(60_000); null }, { _, _ -> }) {} }
    advanceTimeBy(1_000)
    val second = launch { NowRefresh.readEach(listOf(lab, prod), reading, { delay(60_000); null }, { _, _ -> }) {} }
    advanceTimeBy(1_000)
    second.cancel()
    second.join()
    assertEquals(setOf(lab.key), reading.value)
    first.cancel()
  }
}
