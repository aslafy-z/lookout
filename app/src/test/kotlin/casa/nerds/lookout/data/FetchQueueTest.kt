package casa.nerds.lookout.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
