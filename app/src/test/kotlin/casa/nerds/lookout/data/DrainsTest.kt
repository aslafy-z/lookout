package casa.nerds.lookout.data

import casa.nerds.lookout.text.raw
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DrainsTest {
  private var runs = 0
  private val ended = mutableListOf<EndedDrain>()
  private val drains = Drains({ runs++ }, { ended += it })
  private val progress = MutableStateFlow<DrainProgress?>(null)
  private val done = ActionNotices.done(raw("n1 drained"))

  @Test
  fun aDrainIsListedFromItsFirstProgressToItsEnd() = runTest {
    val gate = CompletableDeferred<Unit>()
    val job = launch { drains.during("c", "n1", progress, {}, { done }) { gate.await() } }
    runCurrent()
    // Still waiting for its unlock.
    assertTrue(drains.running.value.isEmpty())
    assertEquals(0, runs)
    progress.value = DrainProgress(0, 3, 0)
    runCurrent()
    progress.value = DrainProgress(1, 3, 1)
    runCurrent()
    assertEquals(listOf("n1" to DrainProgress(1, 3, 1)), drains.running.value.map { it.node to it.progress })
    assertEquals(1, runs)
    gate.complete(Unit)
    job.join()
    assertTrue(drains.running.value.isEmpty())
    assertEquals(listOf(EndedDrain("c", "n1", done)), ended)
  }

  @Test
  fun aStopEndsTheDrainAndTellsNothing() = runTest {
    progress.value = DrainProgress(0, 3, 0)
    var stop = {}
    val job = launch { drains.during("c", "n1", progress, { stop() }, { done }) { CompletableDeferred<Unit>().await() } }
    stop = { job.cancel() }
    runCurrent()
    drains.stop(drains.running.value.single().id)
    job.join()
    assertTrue(drains.running.value.isEmpty())
    assertTrue(ended.isEmpty())
  }

  @Test
  fun aRebootIsListedUntilTheMachineIsBackAndItsEndIsTold() = runTest {
    val end = CompletableDeferred<Notice?>()
    drains.reboot(this, "c", "n1") { end.await() }
    assertEquals(listOf("n1" to null), drains.running.value.map { it.node to it.progress })
    assertEquals(1, runs)
    runCurrent()
    assertTrue(ended.isEmpty())
    end.complete(done)
    runCurrent()
    assertTrue(drains.running.value.isEmpty())
    assertEquals(listOf(EndedDrain("c", "n1", done)), ended)
  }

  @Test
  fun aRebootThatANewerChangeReplacedTellsNothing() = runTest {
    drains.reboot(this, "c", "n1") { null }
    assertEquals(1, runs)
    runCurrent()
    assertTrue(drains.running.value.isEmpty())
    assertTrue(ended.isEmpty())
  }

  @Test
  fun aRebootThatFollowsADrainIsListedBeforeTheDrainLeaves() = runTest {
    progress.value = DrainProgress(3, 3, 0)
    val seen = mutableListOf<Int>()
    val watch = launch(UnconfinedTestDispatcher(testScheduler)) { drains.running.collect { seen += it.size } }
    val end = CompletableDeferred<Notice?>()
    drains.during("c", "n1", progress, {}, { null }) {
      runCurrent()
      drains.reboot(this@runTest, "c", "n1") { end.await() }
    }
    // The service that holds the process has something to hold all along.
    assertEquals(listOf(0, 1, 2, 1), seen)
    assertEquals(null, drains.running.value.single().progress)
    end.complete(null)
    watch.cancel()
  }

  @Test
  fun aSheetIsOpenUntilItIsClosedAndOnlyForItsNode() {
    val ended = EndedDrain("c", "n1", done)
    assertFalse(drains.sheetOpen(ended.tag))
    val close = drains.sheet("c", "n1")
    assertTrue(drains.sheetOpen(ended.tag))
    assertFalse(drains.sheetOpen(ended.copy(node = "n2").tag))
    assertFalse(drains.sheetOpen(ended.copy(clusterKey = "d").tag))
    // One drawn again opens before the one it takes the place of is gone.
    val again = drains.sheet("c", "n1")
    close()
    assertTrue(drains.sheetOpen(ended.tag))
    again()
    assertFalse(drains.sheetOpen(ended.tag))
  }

  @Test
  fun aFailureIsHandedToWhatTellsTheEndAndToTheSheet() = runTest {
    progress.value = DrainProgress(0, 3, 0)
    var said: String? = null
    val result = runCatching { drains.during("c", "n1", progress, {}, { said = it; done }) { error("no route") } }
    assertEquals("no route", said)
    assertTrue(result.exceptionOrNull() is IllegalStateException)
    assertEquals(1, ended.size)
  }
}
