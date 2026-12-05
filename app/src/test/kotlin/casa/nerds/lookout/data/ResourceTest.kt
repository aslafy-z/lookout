package casa.nerds.lookout.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test

class ResourceTest {

  @Test
  fun callersShareOneReadInFlight() = runTest {
    var reads = 0
    val gate = CompletableDeferred<Unit>()
    val resource = Resource(backgroundScope, FetchQueue()) { reads++; gate.await(); "pods" }
    val first = resource.refresh(Priority.VISIBLE)
    runCurrent()
    val second = resource.refresh(Priority.USER)
    assertSame(first, second)
    gate.complete(Unit)
    second.await()
    assertEquals(1, reads)
    assertEquals("pods", resource.state.value.value)
  }

  @Test
  fun aFailedReadKeepsTheLastValue() = runTest {
    var fail = false
    val resource = Resource(backgroundScope, FetchQueue()) { if (fail) error("timeout") else "nodes" }
    resource.refresh(Priority.VISIBLE).await()
    fail = true
    resource.refresh(Priority.USER).await()
    assertEquals("nodes", resource.state.value.value)
    assertEquals("timeout", resource.state.value.error)
  }

  @Test
  fun aTimeoutInsideAReadIsAFailedRead() = runTest {
    val resource = Resource<String>(backgroundScope, FetchQueue()) { withTimeout(10) { awaitCancellation() } }
    val read = resource.refresh(Priority.VISIBLE)
    read.await()
    assertFalse(read.isCancelled)
    assertNotNull(resource.state.value.error)
    assertFalse(resource.state.value.refreshing)
  }
}
