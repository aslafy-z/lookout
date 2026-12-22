package casa.nerds.lookout.data

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedReadTest {
  private var now = 1_000_000L
  private var reads = 0

  @Test
  fun aValueServesUntilItIsOldAndIsPutInTheResource() = runTest {
    val resource = Resource<String>(backgroundScope, FetchQueue(), clock = { now }) { "polled" }
    val shared = SharedRead(resource, keptFor = 1_000, clock = { now }) { "read ${++reads}" }
    assertEquals("read 1", shared.get())
    assertEquals("read 1", resource.last.value.value)
    now += 999
    assertEquals("read 1", shared.get())
    now += 1
    assertEquals("read 2", shared.get())
    // A cache that was cleared is read anew.
    resource.clear()
    assertEquals("read 3", shared.get())
  }

  @Test
  fun thoseWhoAskTogetherShareOneRead() = runTest {
    val resource = Resource<String>(backgroundScope, FetchQueue(), clock = { now }) { "polled" }
    val shared =
      SharedRead(resource, keptFor = 1_000, clock = { now }) {
        delay(50)
        "read ${++reads}"
      }
    assertEquals(List(5) { "read 1" }, List(5) { async { shared.get() } }.awaitAll())
  }

  @Test
  fun aFailureGivesTheOlderValueAndWaitsBeforeItTriesAgain() = runTest {
    val resource = Resource<String>(backgroundScope, FetchQueue(), clock = { now }) { "polled" }
    var down = true
    val shared =
      SharedRead(resource, keptFor = 1_000, clock = { now }) {
        reads++
        if (down) throw IOException("no route") else "read"
      }
    assertTrue("nothing older to give", runCatching { shared.get() }.exceptionOrNull() is IOException)
    resource.early("old")
    now += 1_000
    assertEquals("old", shared.get())
    assertEquals("old", shared.get())
    assertEquals(2, reads)
    down = false
    now += SharedRead.RETRY
    assertEquals("read", shared.get())
  }
}
