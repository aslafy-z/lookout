package casa.nerds.lookout.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
