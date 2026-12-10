package casa.nerds.lookout.widget

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.store.StoredCluster
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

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
    assertEquals(setOf(lab.key) to listOf(prod.key to null), drawn[0])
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
}
