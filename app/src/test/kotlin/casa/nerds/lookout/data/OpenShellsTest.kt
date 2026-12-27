package casa.nerds.lookout.data

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OpenShellsTest {
  private var opened = 0
  private val shells = OpenShells { opened++ }

  private fun names() = shells.open.value.map { it.name }

  @Test
  fun aShellIsListedUntilItsSessionEnds() = runTest {
    val ends = CompletableDeferred<Unit>()
    val first = launch { shells.during("c", "web-0") { ends.await() } }
    runCurrent()
    val second = launch { shells.during("c", "n1") { CompletableDeferred<Unit>().await() } }
    runCurrent()
    assertEquals(listOf("web-0", "n1"), names())
    assertEquals(2, opened)
    ends.complete(Unit)
    first.join()
    assertEquals(listOf("n1"), names())
    second.cancel()
    second.join()
    assertTrue(names().isEmpty())
  }

  @Test
  fun aSessionThatFailsLeavesTheList() = runTest {
    assertTrue(runCatching { shells.during("c", "web-0") { throw IOException("reset") } }.isFailure)
    assertTrue(names().isEmpty())
  }
}
