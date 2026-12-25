package casa.nerds.lookout.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WhileShownTest {
  @Test
  fun theLastValueStaysForTheNextCollectorUntilItsReadIsCleared() = runTest {
    var identity = "admin"
    val read = Resource(backgroundScope, FetchQueue()) { "releases of $identity" }
    val shared = read.state.map { l -> Loaded(l.value?.uppercase()) }.stateIn(backgroundScope, whileShown(read.last), Loaded())
    val shown = launch { shared.collect {} }
    runCurrent()
    assertEquals("RELEASES OF ADMIN", shared.value.value)
    shown.cancel()
    runCurrent()
    assertEquals("RELEASES OF ADMIN", shared.value.value)
    // Another identity, with nothing on screen.
    identity = "reader"
    read.clear()
    runCurrent()
    assertNull(shared.value.value)
    assertEquals("RELEASES OF READER", shared.first { it.value != null }.value)
  }
}
