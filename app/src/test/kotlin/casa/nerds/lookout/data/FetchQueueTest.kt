package casa.nerds.lookout.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FetchQueueTest {

  @Test
  fun aPersonsReadStartsBeforeBackgroundOnes() = runTest {
    val queue = FetchQueue(slots = 1)
    val started = mutableListOf<String>()
    val hold = CompletableDeferred<Unit>()
    launch { queue.run(queue.ticket(Priority.VISIBLE)) { started += "first"; hold.await() } }
    runCurrent()
    launch { queue.run(queue.ticket(Priority.BACKGROUND)) { started += "background" } }
    launch { queue.run(queue.ticket(Priority.USER)) { started += "user" } }
    runCurrent()
    hold.complete(Unit)
    runCurrent()
    assertEquals(listOf("first", "user", "background"), started)
  }

  @Test
  fun theFirstAskedStartsFirstWhicheverRunsFirst() = runTest {
    val queue = FetchQueue(slots = 1)
    val started = mutableListOf<String>()
    val nodes = queue.ticket(Priority.BACKGROUND)
    val events = queue.ticket(Priority.BACKGROUND)
    launch { queue.run(events) { started += "events" } }
    runCurrent()
    assertEquals(emptyList<String>(), started)
    launch { queue.run(nodes) { started += "nodes" } }
    runCurrent()
    assertEquals(listOf("nodes", "events"), started)
  }

  @Test
  fun aTicketThatNeverRunsGivesItsTurnAwayOnce() = runTest {
    val queue = FetchQueue(slots = 1)
    val started = mutableListOf<String>()
    val hold = CompletableDeferred<Unit>()
    val never = queue.ticket(Priority.USER)
    val waiting = queue.ticket(Priority.USER)
    launch { queue.run(queue.ticket(Priority.BACKGROUND)) { started += "first"; hold.await() } }
    launch { queue.run(queue.ticket(Priority.BACKGROUND)) { started += "second" } }
    runCurrent()
    queue.leave(waiting)
    repeat(2) { queue.leave(never) }
    runCurrent()
    assertEquals("one turn, not two", listOf("first"), started)
    hold.complete(Unit)
    runCurrent()
    assertEquals(listOf("first", "second"), started)
  }

  @Test
  fun aPromotedTicketJumpsTheLine() = runTest {
    val queue = FetchQueue(slots = 1)
    val started = mutableListOf<String>()
    val hold = CompletableDeferred<Unit>()
    launch { queue.run(queue.ticket(Priority.VISIBLE)) { hold.await() } }
    runCurrent()
    launch { queue.run(queue.ticket(Priority.VISIBLE)) { started += "visible" } }
    val late = queue.ticket(Priority.BACKGROUND)
    launch { queue.run(late) { started += "promoted" } }
    runCurrent()
    late.promote(Priority.USER)
    hold.complete(Unit)
    runCurrent()
    assertEquals(listOf("promoted", "visible"), started)
  }

  @Test
  fun aCancelledWaiterGivesItsTurnAway() = runTest {
    val queue = FetchQueue(slots = 1)
    val started = mutableListOf<String>()
    val hold = CompletableDeferred<Unit>()
    launch { queue.run(queue.ticket(Priority.VISIBLE)) { hold.await() } }
    runCurrent()
    val gone = launch { queue.run(queue.ticket(Priority.USER)) { started += "gone" } }
    launch { queue.run(queue.ticket(Priority.BACKGROUND)) { started += "next" } }
    runCurrent()
    gone.cancel()
    hold.complete(Unit)
    runCurrent()
    launch { queue.run(queue.ticket(Priority.BACKGROUND)) { started += "after" } }
    runCurrent()
    assertEquals(listOf("next", "after"), started)
  }

  @Test
  fun aClusterWhoseCallsHangLeavesAnotherItsTurns() = runTest {
    val queues = FetchQueues(slots = 3)
    val started = mutableListOf<String>()
    // An API server that never answers: every turn of its cluster is held, and one more read waits.
    repeat(4) { n -> backgroundScope.launch { queues.of("a").run(queues.of("a").ticket(Priority.VISIBLE)) { started += "a$n"; awaitCancellation() } } }
    runCurrent()
    launch { queues.of("b").run(queues.of("b").ticket(Priority.VISIBLE)) { started += "b" } }
    runCurrent()
    assertEquals(listOf("a0", "a1", "a2", "b"), started)
  }

  @Test
  fun aClusterKeepsItsQueueUntilItIsForgotten() {
    val queues = FetchQueues()
    val a = queues.of("a")
    assertSame(a, queues.of("a"))
    queues.forget("a")
    assertNotSame(a, queues.of("a"))
  }
}
