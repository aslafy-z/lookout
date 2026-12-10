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
    // What was being read at each drawing.
    val drawn = mutableListOf<Set<String>>()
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
        drawn += reading.value
      }
    }
    advanceTimeBy(1_000)
    assertEquals(listOf(prod.key to null), saved)
    assertEquals(listOf(setOf(lab.key)), drawn)
    advanceUntilIdle()
    run.join()
    assertEquals(listOf(prod.key to null, lab.key to FailureKind.NO_ANSWER), saved)
    assertEquals(listOf(setOf(lab.key), emptySet<String>()), drawn)
    assertEquals(emptySet<String>(), reading.value)
  }

  @Test
  fun aReadCancelledLeavesNoClusterMarkedAsBeingRead() = runTest {
    val reading = MutableStateFlow(emptySet<String>())
    val run = launch { NowRefresh.readEach(listOf(lab, prod), reading, { delay(60_000); null }, { _, _ -> }) {} }
    advanceTimeBy(1_000)
    assertEquals(setOf(lab.key, prod.key), reading.value)
    run.cancel()
    run.join()
    assertEquals(emptySet<String>(), reading.value)
  }
}
