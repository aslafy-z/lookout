package casa.nerds.lookout.data

import casa.nerds.lookout.text.raw
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ResourceTest {
  private val offline = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("offline"))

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
  fun anEarlyAnswerShowsUntilTheReadEnds() = runTest {
    val gate = CompletableDeferred<Unit>()
    lateinit var resource: Resource<String>
    resource =
      Resource(backgroundScope, FetchQueue()) {
        resource.early("metrics-server")
        gate.await()
        "store"
      }
    val read = resource.refresh(Priority.VISIBLE)
    runCurrent()
    assertEquals("metrics-server", resource.state.value.value)
    assertTrue(resource.state.value.refreshing)
    gate.complete(Unit)
    read.await()
    assertEquals("store", resource.state.value.value)
    assertFalse(resource.state.value.refreshing)
  }

  @Test
  fun aFailedReadKeepsTheLastValue() = runTest {
    var fail = false
    val resource = Resource(backgroundScope, FetchQueue()) { if (fail) error("timeout") else "nodes" }
    resource.refresh(Priority.VISIBLE).await()
    fail = true
    resource.refresh(Priority.USER).await()
    assertEquals("nodes", resource.state.value.value)
    assertEquals(raw("timeout"), resource.state.value.error?.sentence)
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

  @Test
  fun itIsReadWhileCollectedAndNotAfter() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }) { ++reads }
    runCurrent()
    assertEquals(0, reads)
    val first = launch { resource.state.collect {} }
    val second = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, reads)
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(2, reads)
    first.cancel()
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(3, reads)
    second.cancel()
    advanceTimeBy(10_000)
    runCurrent()
    assertEquals(3, reads)
  }

  @Test
  fun aWindowWithAnEndIsReadOnceWhileShown() = runTest {
    var reads = 0
    // A wall clock of today: the first read is due because the time since the epoch passes any poll.
    val today = java.time.Instant.parse("2026-12-13T12:00:00Z")
    val fixed = casa.nerds.lookout.integrations.MetricWindow.between(today.minusSeconds(7200), today.minusSeconds(3600), today)
    val resource = Resource(backgroundScope, FetchQueue(), poll = fixed.poll(today), clock = { today.toEpochMilli() + testScheduler.currentTime }) { ++reads }
    val shown = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, reads)
    advanceTimeBy(24 * 3600_000L)
    runCurrent()
    assertEquals(1, reads)
    shown.cancel()
    assertEquals(Resource.POLL, casa.nerds.lookout.integrations.MetricWindow.HOUR.poll())
  }

  @Test
  fun aPollThatChangesWhileShownTakesOverAtTheNextRead() = runTest {
    var reads = 0
    var every = 1_000L
    val resource = Resource(backgroundScope, FetchQueue(), clock = { START + testScheduler.currentTime }, pollOf = { every }) { ++reads }
    val shown = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, reads)
    advanceTimeBy(1_001)
    runCurrent()
    assertEquals(2, reads)
    // Slowed down: the same read waits the longer poll, without a read of its own for the change.
    every = 10_000L
    advanceTimeBy(9_000)
    runCurrent()
    assertEquals(2, reads)
    advanceTimeBy(1_100)
    runCurrent()
    assertEquals(3, reads)
    shown.cancel()
  }

  @Test
  fun collectingAgainResumesTheReads() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }) { ++reads }
    val first = launch { resource.state.collect {} }
    runCurrent()
    first.cancel()
    advanceTimeBy(10_000)
    val seen = mutableListOf<Int?>()
    val second = launch { resource.state.collect { seen += it.value } }
    runCurrent()
    assertEquals(2, reads)
    assertEquals(1, seen.first())
    assertEquals(2, seen.last())
    second.cancel()
  }

  @Test
  fun itTellsSinceWhenNobodyCollectsIt() = runTest {
    val resource = Resource(backgroundScope, FetchQueue(), clock = { START + testScheduler.currentTime }) { "pods" }
    assertEquals(START, resource.idleSince)
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    assertNull(resource.idleSince)
    advanceTimeBy(500)
    watcher.cancel()
    runCurrent()
    assertEquals(START + 500, resource.idleSince)
  }

  @Test
  fun aLiveStreamStandsInForThePolling() = runTest {
    var reads = 0
    val stream = MutableSharedFlow<String>()
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }, live = stream) { reads++; "listed" }
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    stream.emit("watched")
    runCurrent()
    assertEquals("watched", resource.state.value.value)
    assertTrue(resource.state.value.live)
    advanceTimeBy(10_000)
    runCurrent()
    assertEquals(0, reads)
    watcher.cancel()
    runCurrent()
    assertEquals(0, stream.subscriptionCount.value)
    assertFalse(resource.state.value.live)
  }

  @Test
  fun aStreamThatEndsDatesItsValueAtItsEnd() = runTest {
    val stream =
      flow<String> {
        emit("watched")
        delay(10_000)
        error("connection reset")
      }
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }, live = stream) { error("poll failed") }
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(START, resource.state.value.fetchedAt)
    advanceTimeBy(10_001)
    runCurrent()
    // The quiet stream kept the value current until it ended; the poll that took over failed.
    assertEquals("watched", resource.state.value.value)
    assertEquals(START + 10_000, resource.state.value.fetchedAt)
    assertTrue(resource.state.value.error != null)
    watcher.cancel()
  }

  @Test
  fun aReadAskedForWhileLiveKeepsTheMark() = runTest {
    val stream = MutableSharedFlow<String>()
    val resource = Resource(backgroundScope, FetchQueue(), clock = { START + testScheduler.currentTime }, live = stream) { "listed" }
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    stream.emit("watched")
    runCurrent()
    resource.refresh(Priority.USER).await()
    assertEquals("listed", resource.state.value.value)
    assertTrue(resource.state.value.live)
    watcher.cancel()
  }

  @Test
  fun aFailedStreamFallsBackToPollingAndIsTriedAgain() = runTest {
    var reads = 0
    var streams = 0
    val stream =
      flow<String> {
        if (streams++ == 0) error("connection reset")
        emit("watched")
        awaitCancellation()
      }
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }, live = stream) { reads++; "listed" }
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, reads)
    assertEquals("listed", resource.state.value.value)
    assertFalse(resource.state.value.live)
    advanceTimeBy(5_000)
    runCurrent()
    assertEquals(6, reads)
    advanceTimeBy(Resource.LIVE_RETRY)
    runCurrent()
    assertEquals(2, streams)
    assertEquals("watched", resource.state.value.value)
    assertTrue(resource.state.value.live)
    val readsOnceLive = reads
    advanceTimeBy(10_000)
    runCurrent()
    assertEquals(readsOnceLive, reads)
    watcher.cancel()
  }

  @Test
  fun aStreamTheServerLacksIsNotTriedAgain() = runTest {
    var reads = 0
    var streams = 0
    val stream =
      flow<String> {
        streams++
        throw UnsupportedOperationException("unimplemented")
      }
    val resource =
      Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }, live = stream, retryLive = { it !is UnsupportedOperationException }) { reads++; "listed" }
    val watcher = launch { resource.state.collect {} }
    advanceTimeBy(5 * Resource.LIVE_RETRY)
    runCurrent()
    assertEquals(1, streams)
    assertTrue(reads > 100)
    assertEquals("listed", resource.state.value.value)
    watcher.cancel()
  }

  @Test
  fun aTimeoutInsideTheStreamIsAFailedStream() = runTest {
    var reads = 0
    val stream = flow<String> { withTimeout(10) { awaitCancellation() } }
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }, live = stream) { reads++; "listed" }
    val watcher = launch { resource.state.collect {} }
    advanceTimeBy(100)
    runCurrent()
    assertEquals(1, reads)
    assertEquals("listed", resource.state.value.value)
    watcher.cancel()
  }

  @Test
  fun aStaleReadShownIsReadAgainAtOnceAndKeepsItsValueMeanwhile() = runTest {
    var reads = 0
    val gate = CompletableDeferred<Unit>()
    val resource = Resource(backgroundScope, FetchQueue(), poll = 60_000, clock = { START + testScheduler.currentTime }) { if (++reads > 1) gate.await(); reads }
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    assertTrue(resource.shown)
    resource.stale()
    runCurrent()
    assertEquals(2, reads)
    assertEquals(1, resource.state.value.value)
    gate.complete(Unit)
    runCurrent()
    assertEquals(2, resource.state.value.value)
    watcher.cancel()
  }

  @Test
  fun aStaleReadNotShownIsReadByTheNextScreenThatShowsIt() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 60_000, clock = { START + testScheduler.currentTime }) { ++reads }
    val first = launch { resource.state.collect {} }
    runCurrent()
    first.cancel()
    runCurrent()
    assertFalse(resource.shown)
    resource.stale()
    runCurrent()
    assertEquals(1, reads)
    val second = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(2, reads)
    second.cancel()
  }

  @Test
  fun aReadOfAScopeThatIsGoneLeavesItsTurn() = runTest {
    val queue = FetchQueue(slots = 1)
    val gone = CoroutineScope(Job().apply { cancel() })
    Resource(gone, queue) { "pods" }.refresh(Priority.USER).join()
    assertEquals("nodes", queue.run(queue.ticket(Priority.BACKGROUND)) { "nodes" })
  }

  private companion object {
    const val START = 1_000_000L
  }

  @Test
  fun aRegistryClearsEveryReadOfItsScope() = runTest {
    val registry = ResourceRegistry()
    val scope = CoroutineScope(backgroundScope.coroutineContext + registry)
    var reads = 0
    val first = Resource(scope, FetchQueue()) { reads++; "nodes" }
    val second = Resource(scope, FetchQueue()) { reads++; "pods" }
    first.refresh(Priority.USER).await()
    second.refresh(Priority.USER).await()
    registry.clearAll()
    assertNull(first.state.value.value)
    assertNull(second.state.value.value)
    // Nobody collects them, so nothing is read again until a screen does.
    runCurrent()
    assertEquals(2, reads)
  }

  @Test
  fun aClearedReadThatIsShownIsReadAgain() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue()) { reads++; "v$reads" }
    val shown = backgroundScope.launch { resource.state.collect {} }
    runCurrent()
    assertEquals("v1", resource.state.value.value)
    resource.clear()
    runCurrent()
    assertEquals("v2", resource.state.value.value)
    shown.cancel()
  }

  @Test
  fun aReadThatAnswersInTheMomentItIsClearedIsForgottenToo() = runTest {
    val disk = Disk<String>()
    lateinit var resource: Resource<String>
    // The clear comes when the answer is there: the read ends all the same.
    resource = Resource(backgroundScope, FetchQueue(), saved = disk) { "secrets of the admin".also { resource.clear() } }
    resource.refresh(Priority.VISIBLE).join()
    runCurrent()
    assertNull(resource.last.value.value)
    assertNull(resource.last.value.error)
    assertTrue(disk.writes.isEmpty())
  }

  @Test
  fun aPullDoesNotReplaceWhatTheStreamToldMeanwhile() = runTest {
    val stream = MutableSharedFlow<String>()
    val resource =
      Resource(backgroundScope, FetchQueue(), clock = { START + testScheduler.currentTime }, live = stream) {
        delay(1_000)
        "listed before"
      }
    val watcher = launch { resource.state.collect {} }
    runCurrent()
    val pull = resource.refresh(Priority.USER)
    advanceTimeBy(500)
    stream.emit("watched since")
    pull.await()
    assertEquals("watched since", resource.state.value.value)
    assertFalse(resource.state.value.refreshing)
    assertTrue(resource.state.value.live)
    watcher.cancel()
  }

  @Test
  fun aPageThatReadsOnceTakesAFreshValueAsItIsAndReadsAnOldOneAgain() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }) { ++reads }
    assertEquals(1, resource.current())
    advanceTimeBy(500)
    assertEquals(1, resource.current())
    advanceTimeBy(600)
    assertEquals(2, resource.current())
    assertEquals(2, reads)
  }

  @Test
  fun aPageThatReadsOnceKeepsTheLastValueWhenTheReadFails() = runTest {
    var fail = false
    val resource = Resource(backgroundScope, FetchQueue(), poll = 1_000, clock = { START + testScheduler.currentTime }) { if (fail) error("timeout") else "services" }
    assertEquals("services", resource.current())
    fail = true
    advanceTimeBy(2_000)
    assertEquals("services", resource.current())
    val never = Resource<String>(backgroundScope, FetchQueue()) { error("timeout") }
    assertNull(never.current())
  }

  @Test
  fun onlyAnAnswerSinceThenCounts() {
    assertTrue(Loaded("v1", fetchedAt = START).answeredSince(START))
    assertFalse(Loaded("v1", fetchedAt = START - 1).answeredSince(START))
    // What a failed read keeps was read before it failed.
    assertFalse(Loaded("v1", fetchedAt = START, error = ReadFailure(FailureKind.NO_ANSWER, raw("timeout"), raw("timeout"))).answeredSince(START))
    assertFalse(Loaded<String>().answeredSince(START))
  }

  @Test
  fun whatIsKeptWaitsForItsReadUntilItAnswersOrFails() {
    fun behind(l: Loaded<String>) = l.behind(now = START, window = 60_000)
    assertTrue("never read", behind(Loaded()))
    assertTrue("on disk since an earlier run", behind(Loaded("a", fetchedAt = START - 1_000, held = true)))
    assertTrue("read long ago", behind(Loaded("a", fetchedAt = START - 60_001, refreshing = true)))
    assertFalse("read lately", behind(Loaded("a", fetchedAt = START - 30_000, refreshing = true)))
    assertFalse("followed", behind(Loaded("a", fetchedAt = START - 90_000, live = true)))
    assertFalse("the failure is told", behind(Loaded("a", fetchedAt = START - 90_000, error = offline)))
  }

  @Test
  fun aHeldValueShowsUntilAReadAnswersAndStaysWhenItFails() = runTest {
    var down = true
    val resource = Resource(backgroundScope, FetchQueue(), clock = { START + testScheduler.currentTime }) { if (down) throw ReadFailedException(offline) else "new" }
    resource.hold(Loaded("held", fetchedAt = START - 60_000))
    assertEquals("held", resource.state.value.value)
    assertEquals(START - 60_000, resource.state.value.fetchedAt)
    resource.refresh(Priority.USER).await()
    assertEquals("held", resource.state.value.value)
    assertEquals(START - 60_000, resource.state.value.fetchedAt)
    assertEquals(FailureKind.OFFLINE, resource.state.value.error?.kind)
    down = false
    resource.refresh(Priority.USER).await()
    assertEquals("new", resource.state.value.value)
    assertNull(resource.state.value.error)
    // A value read is never replaced by a held one.
    resource.hold(Loaded("older", fetchedAt = START - 120_000))
    assertEquals("new", resource.state.value.value)
  }

  @Test
  fun aReadTheNetworkFailedIsTriedAgainSoonWhateverItsPoll() = runTest {
    var reads = 0
    val resource = Resource(backgroundScope, FetchQueue(), poll = 5 * 60_000, clock = { START + testScheduler.currentTime }) { reads++; throw ReadFailedException(offline) }
    val shown = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, reads)
    advanceTimeBy(Resource.POLL)
    runCurrent()
    assertEquals(2, reads)
    shown.cancel()
  }

  @Test
  fun aRefusedReadKeepsItsOwnPoll() = runTest {
    var reads = 0
    val refused = ReadFailure(FailureKind.FORBIDDEN, raw("forbidden"), raw("forbidden"))
    val resource = Resource(backgroundScope, FetchQueue(), poll = 5 * 60_000, clock = { START + testScheduler.currentTime }) { reads++; throw ReadFailedException(refused) }
    val shown = launch { resource.state.collect {} }
    runCurrent()
    advanceTimeBy(Resource.POLL)
    runCurrent()
    assertEquals(1, reads)
    advanceTimeBy(5 * 60_000L)
    runCurrent()
    assertEquals(2, reads)
    shown.cancel()
  }

  /** What a read keeps on disk, in memory. */
  private class Disk<T>(var kept: Loaded<T>? = null) : Saved<T> {
    val writes = mutableListOf<Pair<T, Long>>()

    override suspend fun read(): Loaded<T>? = kept

    override suspend fun write(value: T, readAt: Long, epoch: Int) {
      writes += value to readAt
      kept = Loaded(value, readAt)
    }
  }

  @Test
  fun aColdStartOfflineOpensOnWhatWasKeptAndKeepsIt() = runTest {
    val disk = Disk(Loaded(listOf("node-a"), fetchedAt = START - 3_600_000))
    val resource = Resource(backgroundScope, FetchQueue(), clock = { START + testScheduler.currentTime }, saved = disk) { throw ReadFailedException(offline) }
    val shown = launch { resource.state.collect {} }
    runCurrent()
    val state = resource.state.value
    assertEquals(listOf("node-a"), state.value)
    assertEquals(START - 3_600_000, state.fetchedAt)
    assertTrue(state.held)
    assertEquals(FailureKind.OFFLINE, state.error?.kind)
    // Nothing read, nothing written over what was kept.
    assertTrue(disk.writes.isEmpty())
    shown.cancel()
  }

  @Test
  fun aReadReplacesWhatWasKeptAndIsKeptInTurnAtMostEverySoOften() = runTest {
    var reads = 0
    val disk = Disk(Loaded(0, fetchedAt = START - 3_600_000))
    val resource = Resource(backgroundScope, FetchQueue(), poll = 30_000, clock = { START + testScheduler.currentTime }, saved = disk) { ++reads }
    val shown = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, resource.state.value.value)
    assertFalse(resource.state.value.held)
    assertEquals(listOf(1 to START), disk.writes)
    advanceTimeBy(Resource.SAVE_EVERY - 1)
    runCurrent()
    assertEquals(1, disk.writes.size)
    advanceTimeBy(30_000)
    runCurrent()
    assertEquals(2, disk.writes.size)
    shown.cancel()
  }

  @Test
  fun aHeldValueIsNotAnAnswer() {
    val held = Loaded(listOf("node-a"), fetchedAt = 1_000L, held = true)
    assertFalse(answering(held))
    assertTrue(answering(held.copy(held = false)))
  }

  @Test
  fun aNetworkFoundAgainReadsAtOnceWhatFailedOnTheWay() = runTest {
    val registry = ResourceRegistry()
    val scope = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + registry)
    var down = true
    var reads = 0
    val cut = Resource(scope, FetchQueue(), poll = 5 * 60_000, clock = { START + testScheduler.currentTime }) { reads++; if (down) throw ReadFailedException(offline) else "nodes" }
    val refused = ReadFailure(FailureKind.FORBIDDEN, raw("forbidden"), raw("forbidden"))
    var refusals = 0
    val denied = Resource<String>(scope, FetchQueue(), poll = 5 * 60_000, clock = { START + testScheduler.currentTime }) { refusals++; throw ReadFailedException(refused) }
    val shown = launch { cut.state.collect {} }
    val shownToo = launch { denied.state.collect {} }
    runCurrent()
    assertEquals(1, reads)
    down = false
    registry.retryFailed()
    runCurrent()
    assertEquals(2, reads)
    assertEquals("nodes", cut.state.value.value)
    // A refusal is no failure of the way: it waits for its poll.
    assertEquals(1, refusals)
    // New credentials are what it waited for; what was read well is left alone.
    registry.retryRefused()
    runCurrent()
    assertEquals(2, refusals)
    assertEquals(2, reads)
    shown.cancel()
    shownToo.cancel()
  }

  @Test
  fun anUnchangedValueIsWrittenAgainOnlySeldom() = runTest {
    val disk = Disk<String>()
    val resource = Resource(backgroundScope, FetchQueue(), poll = 30_000, clock = { START + testScheduler.currentTime }, saved = disk) { "same" }
    val shown = launch { resource.state.collect {} }
    runCurrent()
    assertEquals(1, disk.writes.size)
    advanceTimeBy(Resource.SAVE_SAME_EVERY - 30_000)
    runCurrent()
    assertEquals(1, disk.writes.size)
    advanceTimeBy(60_000)
    runCurrent()
    assertEquals(2, disk.writes.size)
    shown.cancel()
  }

  @Test
  fun aHeldListIsUnreadUntilThisRunReadsIt() {
    assertTrue(Loaded(listOf("node-a"), fetchedAt = 1L, error = offline, held = true).unread)
    assertFalse(Loaded(listOf("node-a"), fetchedAt = 1L, error = offline).unread)
    assertTrue(Loaded<List<String>>(error = offline).unread)
    assertFalse(Loaded(listOf("node-a"), fetchedAt = 1L, held = true).unread)
  }
}
