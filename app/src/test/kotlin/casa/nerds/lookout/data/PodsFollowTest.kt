package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.ListMeta
import casa.nerds.lookout.kube.PodList
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.WatchEvent
import casa.nerds.lookout.text.raw
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PodsFollowTest {
  private fun pod(name: String) = KubePod(metadata = PodMeta(name = name))

  private fun pods(n: Int) = PodList(ListMeta(resourceVersion = "7"), List(n) { pod("p$it") })

  private val told = ArrayList<Pair<List<String?>, Boolean>>()
  private val listedAt = ArrayList<Long>()

  private fun TestScope.follow(list: suspend () -> PodList?, watch: (String) -> Flow<WatchEvent<KubePod>>) =
    backgroundScope.launch {
      followPods({ listedAt += currentTime / 1_000; list() }, watch).collect { now -> told += now.pods.map { it.metadata.name } to now.current }
    }

  @Test
  fun podsAreListedOnceAndThenWatched() = runTest {
    var from: String? = null
    follow({ pods(2) }) { version ->
      from = version
      flow {
        emit(WatchEvent.Added(pod("new")))
        emit(WatchEvent.Bookmark("8"))
        emit(WatchEvent.Deleted(pod("p0")))
        awaitCancellation()
      }
    }
    advanceTimeBy(600_000)
    assertEquals("7", from)
    assertEquals(listOf(5L), listedAt)
    assertEquals(listOf(listOf("p0", "p1") to true, listOf("p0", "p1", "new") to true, listOf("p1", "new") to true), told)
  }

  @Test
  fun aWatchThatEndsOrFailsIsFollowedByANewList() = runTest {
    val ends = ArrayDeque(listOf<Flow<WatchEvent<KubePod>>>(flowOf(), flowOf(WatchEvent.Error(410, raw("too old"))), flow { throw IOException("cut") }, flow { awaitCancellation() }))
    follow({ pods(1) }) { ends.removeFirst() }
    advanceTimeBy(600_000)
    assertEquals(listOf(5L, 10L, 15L, 20L), listedAt)
    assertEquals(listOf(true, false, true, false, true, false, true), told.map { it.second })
  }

  @Test
  fun manyPodsThatCannotBeWatchedAreListedLessOften() = runTest {
    follow({ pods(300) }) { flow { throw IOException("403") } }
    advanceTimeBy(66_000)
    assertEquals(listOf(5L, 35L, 65L), listedAt)
  }

  @Test
  fun aListThatFailsTellsNothingAndAWorkloadGoneHasNoPods() = runTest {
    var n = 0
    follow({ if (n++ == 0) throw IOException("down") else null }) { flowOf() }
    advanceTimeBy(11_000)
    assertEquals(listOf(5L, 10L), listedAt)
    assertEquals(listOf(emptyList<String?>() to true, emptyList<String?>() to false), told)
  }
}
