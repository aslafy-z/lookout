package casa.nerds.lookout.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PageReadsTest {

  private val start = 1_000_000L

  @Test
  fun aPullIsWaitedForUntilItAnswers() = runTest {
    val gate = CompletableDeferred<Unit>()
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue()) { if (++reads > 1) gate.await(); "pods" }
    resource.refresh(Priority.VISIBLE).await()
    val pull = resource.refresh(Priority.USER)
    runCurrent()
    assertEquals(Wait.PERSON, resource.waiting.value)
    gate.complete(Unit)
    pull.await()
    assertNull(resource.waiting.value)
  }

  @Test
  fun aPulledPageReadsAgainWhatItShowsButWhatHardlyChanges() = runTest {
    val made = mutableListOf<String>()
    var served = true
    fun read(name: String, poll: Long, everyMachine: Boolean = false) = Resource(backgroundScope, FetchQueue(), poll = poll, everyMachine = everyMachine) { made += name; if (name == "kinds" && !served) error("down"); name }
    val silences = read("silences", Resource.POLL)
    val quotas = read("quotas", ClusterData.SLOW_POLL)
    val kinds = read("kinds", ClusterData.CATALOG_POLL)
    val fill = read("fill", ClusterData.SLOW_POLL, everyMachine = true)
    val elsewhere = read("elsewhere", Resource.POLL)
    val page = PageReads()
    val shown = listOf(silences, quotas, kinds, fill).map { r -> launch(page) { r.state.collect {} } }
    runCurrent()
    made.clear()
    page.pulled()
    runCurrent()
    assertEquals(listOf("quotas", "silences"), made.sorted())
    assertNull(elsewhere.last.value.value)

    // A read that failed is tried again, however seldom it is made.
    served = false
    kinds.refresh(Priority.VISIBLE).await()
    served = true
    page.pulled()
    runCurrent()
    assertNull(kinds.last.value.error)
    shown.forEach { it.cancel() }
  }

  @Test
  fun aFirstReadAndARoutinePollAreNotWaitedFor() = runTest {
    val gate = CompletableDeferred<Unit>()
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 30_000, clock = { start + testScheduler.currentTime }) { if (++reads > 1) gate.await(); reads }
    val first = resource.refresh(Priority.VISIBLE)
    assertNull(resource.waiting.value)
    first.await()
    advanceTimeBy(30_000)
    val poll = resource.refresh(Priority.VISIBLE)
    runCurrent()
    assertNull(resource.waiting.value)
    gate.complete(Unit)
    poll.await()
  }

  @Test
  fun aValueOlderThanItsPollIsOverdueUnlessTheLastReadFailed() = runTest {
    var fail = false
    val gate = CompletableDeferred<Unit>()
    val resource = Resource(backgroundScope, FetchQueue(), poll = 30_000, clock = { start + testScheduler.currentTime }) { if (fail) error("refused") else gate.await(); "nodes" }
    gate.complete(Unit)
    resource.refresh(Priority.VISIBLE).await()
    advanceTimeBy(30_000 + Resource.OVERDUE_SLACK)
    fail = true
    val late = resource.refresh(Priority.VISIBLE)
    assertEquals(Wait.OVERDUE, resource.waiting.value)
    late.await()
    assertNull(resource.waiting.value)
    // The page says the read failed; retrying on its own is not a wait to show.
    resource.refresh(Priority.VISIBLE)
    assertNull(resource.waiting.value)
  }

  @Test
  fun aChangeIsWaitedForUntilAReadStartedAfterItAnswers() = runTest {
    var reads = 0
    val gates = List(3) { CompletableDeferred<Unit>() }
    val resource = Resource(backgroundScope, FetchQueue(), clock = { start + testScheduler.currentTime }) { gates[reads++].await(); reads }
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    // The read on its way left before the change: it does not show it.
    advanceTimeBy(10)
    resource.stale(why = Wait.WRITE)
    assertEquals(Wait.WRITE, resource.waiting.value)
    gates[0].complete(Unit)
    runCurrent()
    assertEquals(1, resource.state.value.value)
    assertEquals(Wait.WRITE, resource.waiting.value)
    // The read made after it does.
    gates[1].complete(Unit)
    runCurrent()
    assertEquals(2, resource.state.value.value)
    assertNull(resource.waiting.value)
    watcher.cancel()
  }

  @Test
  fun aChangeExpectedIsWaitedForFromThenOn() = runTest {
    val resource = Resource(backgroundScope, FetchQueue(), clock = { start + testScheduler.currentTime }) { "nodes" }
    resource.refresh(Priority.VISIBLE).await()
    resource.expect(Wait.WRITE)
    assertEquals(Wait.WRITE, resource.waiting.value)
    advanceTimeBy(1_000)
    resource.stale(why = Wait.WRITE)
    // Nobody shows it: the next page to show it reads it and waits for that read.
    assertEquals(Wait.WRITE, resource.waiting.value)
    resource.refresh(Priority.VISIBLE).await()
    assertNull(resource.waiting.value)
  }

  @Test
  fun aPageCountsWhatItCollectsWhileItDoes() = runTest {
    val page = PageReads()
    val gate = CompletableDeferred<Unit>()
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue()) { if (++reads > 1) gate.await(); "pods" }
    val elsewhere = PageReads()
    val shown = launch(page) { resource.state.collect {} }
    runCurrent()
    resource.refresh(Priority.USER)
    assertEquals(Wait.PERSON, page.waiting.first())
    assertNull(elsewhere.waiting.first())
    shown.cancel()
    runCurrent()
    assertNull(page.waiting.first())
    gate.complete(Unit)
  }

  @Test
  fun aPageCountsAFlowItCollectsAndTheCallsItWaitsFor() = runTest {
    val page = PageReads()
    val read =
      object : Awaited {
        override val waiting = kotlinx.coroutines.flow.MutableStateFlow<Wait?>(Wait.OVERDUE)
      }
    val shown = launch(page) { flowOf(1).onPage(read).collect { kotlinx.coroutines.awaitCancellation() } }
    runCurrent()
    assertEquals(Wait.OVERDUE, page.waiting.first())
    val gate = CompletableDeferred<Unit>()
    val call = launch { page.call(Wait.WRITE) { gate.await() } }
    runCurrent()
    assertEquals(Wait.WRITE, page.waiting.first())
    gate.complete(Unit)
    call.join()
    assertEquals(Wait.OVERDUE, page.waiting.first())
    shown.cancel()
    runCurrent()
    assertNull(page.waiting.first())
  }

  @Test
  fun aReadAPersonChoseIsWaitedForFromItsFirstRead() = runTest {
    val gate = CompletableDeferred<Unit>()
    val resource = Resource(backgroundScope, FetchQueue()) { gate.await(); "7d" }
    // The page's poll starts the first read; the person's choice raises it.
    resource.refresh(Priority.VISIBLE)
    assertNull(resource.waiting.value)
    resource.ask()
    assertEquals(Wait.PERSON, resource.waiting.value)
    gate.complete(Unit)
    runCurrent()
    assertNull(resource.waiting.value)
    assertEquals("7d", resource.state.value.value)
  }

  @Test
  fun aReadAPersonChoseIsReadAgainOnlyWhenNotCurrent() = runTest {
    var reads = 0
    val gate = CompletableDeferred<Unit>()
    val resource = Resource(backgroundScope, FetchQueue(), poll = 30_000, clock = { start + testScheduler.currentTime }) { if (++reads > 1) gate.await(); reads }
    resource.refresh(Priority.VISIBLE).await()
    // Back on a window read a moment ago: it shows at once, nothing to wait for.
    resource.ask()
    runCurrent()
    assertEquals(1, reads)
    assertNull(resource.waiting.value)
    advanceTimeBy(30_000)
    resource.ask()
    runCurrent()
    assertEquals(2, reads)
    assertEquals(Wait.PERSON, resource.waiting.value)
    gate.complete(Unit)
    runCurrent()
    assertNull(resource.waiting.value)
  }

  @Test
  fun thePersonIsTheStrongestWait() {
    assertEquals(Wait.PERSON, stronger(Wait.OVERDUE, Wait.PERSON))
    assertEquals(Wait.WRITE, stronger(Wait.WRITE, Wait.OVERDUE))
    assertEquals(Wait.OVERDUE, stronger(null, Wait.OVERDUE))
    assertNull(stronger(null, null))
  }
}
