package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateWaiting
import casa.nerds.lookout.kube.StreamIdleException
import casa.nerds.lookout.text.raw
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveTailTest {

  private val t0 = Instant.parse("2026-12-09T05:51:00Z")

  private fun line(s: Long, text: String) = LogLine(null, text, t0.plusSeconds(s))

  private fun cont(text: String) = LogLine(null, text)

  private val failure = ReadFailure(FailureKind.NO_ANSWER, raw("no answer"), raw("no answer"))

  /** A tail over fake streams: each opening takes the next channel of [opens], and what was delivered is the screen. */
  private class Fixture(scope: TestScope, private val start: Instant, var end: TailStop? = null, var closedEnds: Boolean = false, var answers: Boolean = true, ran: Boolean = false) {
    val opens = ArrayList<Channel<LogLine>>()
    val sinces = ArrayList<Instant?>()
    val screen = ArrayList<LogLine>()

    /** Each batch delivered, as the screen draws it. */
    val batches = ArrayList<List<LogLine>>()
    val tail =
      LiveTail(
        scope.backgroundScope,
        open = { _, since, answered ->
          sinces += since
          if (answers) answered()
          Channel<LogLine>(Channel.UNLIMITED).also { opens += it }.consumeAsFlow()
        },
        ended = { _, broke -> end ?: TailEnd.Closed.takeIf { closedEnds && broke == null } },
        describe = { ReadFailure(FailureKind.NO_ANSWER, raw("no answer"), raw("no answer")) },
        shown = { screen.toList() },
        deliver = {
          batches += it
          screen += it
        },
        clock = { start.plusMillis(scope.testScheduler.currentTime) },
        ranSince = { _, _ -> ran },
      )
  }

  /** The screen after a stream that showed `a` at 1 s came back with [missed], its container started again meanwhile when it [ran]. */
  private fun cameBackWith(vararg missed: LogLine, ran: Boolean = false, away: Int = 0): List<LogLine> {
    var screen = emptyList<LogLine>()
    runTest {
      val f = Fixture(this, t0, ran = ran)
      f.tail.start(listOf("web/app"))
      runCurrent()
      f.opens[0].send(line(1, "a"))
      advanceTimeBy(LiveTail.SETTLE_MS + 200)
      f.tail.stop()
      f.tail.reopen(all = true)
      runCurrent()
      missed.forEach { f.opens[1].send(it) }
      advanceTimeBy(LiveTail.SETTLE_MS + 200)
      screen = LogLine.insertAll(emptyList(), f.screen)
      assertEquals(away, f.tail.reconnected.value?.away)
    }
    return screen
  }

  @Test
  fun linesLeftOutOfALongAbsenceAreSaidWhereTheyWouldBe() {
    val cut = cameBackWith(line(7, "x"), line(8, "y"), line(9, "z"))
    assertEquals(listOf("a", "", "x", "y", "z"), cut.map { it.text })
    assertEquals(LogMarker.Skipped, cut[1].marker)
    assertEquals("web" to "app", cut[1].source to cut[1].container)
  }

  @Test
  fun anAbsenceReadWholeSaysNothing() {
    // The last line shown comes again first: nothing is between.
    assertEquals(listOf("a", "x", "y"), cameBackWith(line(1, "a"), line(7, "x"), line(8, "y"), away = 2).map { it.text })
    // Another run of the container: its restart has a marker of its own.
    assertEquals(listOf("a", "x"), cameBackWith(line(7, "x"), ran = true, away = 1).map { it.text })
  }

  @Test
  fun aFewLinesThatDoNotFollowTheLastOneShownSaySoToo() {
    // The node rotated the file, or the answer is slow: however few came, the ones before are missing.
    assertEquals(listOf("a", "", "x"), cameBackWith(line(7, "x")).map { it.text })
  }

  @Test
  fun aPodMadeAgainUnderItsNameIsFollowedOnceItRuns() {
    fun pod(uid: String) = KubePod(metadata = PodMeta(name = "db-0", uid = uid))
    assertTrue(madeAgain(pod("1"), pod("2")))
    assertFalse(madeAgain(pod("1"), pod("1")))
    assertFalse("the first read", madeAgain(null, pod("1")))
    val deleted = TailState.Ended(TailEnd.Deleted)
    val pulling = ContainerStatus(name = "app", state = ContainerState(waiting = StateWaiting("ContainerCreating")))
    val running = ContainerStatus(name = "app", state = ContainerState(running = StateRunning("2026-12-09T05:52:00Z")))
    assertFalse(reopens(deleted, pulling, null, madeAgain = true))
    assertTrue(reopens(deleted, running, null, madeAgain = true))
    assertFalse(reopens(deleted, running, null))
  }

  @Test
  fun aBrokenStreamOpensAgainFromItsLastLineWithoutDoublingIt() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    f.opens[0].send(line(2, "b"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    f.opens[0].close(IOException("Software caused connection abort"))
    runCurrent()
    assertTrue(f.tail.states.value["web"] is TailState.Reconnecting)
    advanceTimeBy(backoffMs(1) + 1)
    assertEquals(t0.plusSeconds(2), f.sinces[1])
    // The server sends again from the second of the last line shown.
    f.opens[1].send(line(2, "b"))
    f.opens[1].send(line(3, "c"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(listOf("a", "b", "c"), f.screen.map { it.text })
    assertEquals(TailState.Live, f.tail.states.value["web"])
    assertEquals(1, f.tail.reconnected.value?.away)
  }

  @Test
  fun aStreamThatStopsKeepsTheTimeOfItsLastLine() = runTest {
    val f = Fixture(this, t0, ran = true)
    f.tail.start(listOf("web"))
    runCurrent()
    assertNull(f.tail.stoppedAfter("web"))
    f.opens[0].send(line(1, "a"))
    f.opens[0].send(line(2, "b"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // Its container exited and runs again: the stream closes and opens again on the new run.
    f.opens[0].close()
    runCurrent()
    advanceTimeBy(backoffMs(1) + 1)
    f.opens[1].send(line(3, "c"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(listOf("a", "b", "c"), f.screen.map { it.text })
    // The run that ended wrote its last line at 2 s: a restart marker goes after it.
    assertEquals(t0.plusSeconds(2), f.tail.stoppedAfter("web"))
    assertEquals(1, f.tail.stops("web"))
  }

  @Test
  fun aQuietStreamOpenedAgainDidNotStop() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // No ping for a while: opened again as it stood, its run goes on.
    f.opens[0].close(StreamIdleException(120_000))
    runCurrent()
    assertEquals(0, f.tail.stops("web"))
    assertNull(f.tail.stoppedAfter("web"))
  }

  @Test
  fun aStreamThatCannotOpenFailsAfterItsAttemptsAndARetryClearsTheFailure() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    repeat(LiveTail.ATTEMPTS + 1) { i ->
      f.opens[i].close(IOException("refused"))
      runCurrent()
      if (i < LiveTail.ATTEMPTS) advanceTimeBy(backoffMs(i + 1) + 1)
    }
    assertTrue(f.tail.states.value["web"] is TailState.Failed)
    // A person asks again (Retry, Follow), or the network comes back: the failure goes at once.
    f.tail.reopen(all = false)
    assertTrue(f.tail.states.value["web"] is TailState.Reconnecting)
    runCurrent()
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(TailState.Live, f.tail.states.value["web"])
  }

  @Test
  fun aSourceThatIsOverIsNotOpenedAgain() = runTest {
    val f = Fixture(this, t0, end = TailEnd.Exited(1, t0))
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].close()
    runCurrent()
    assertEquals(TailState.Ended(TailEnd.Exited(1, t0)), f.tail.states.value["web"])
    advanceTimeBy(60_000)
    assertEquals(1, f.opens.size)
    f.tail.reopen(all = true)
    runCurrent()
    assertEquals(1, f.opens.size)
  }

  @Test
  fun streamsClosedInTheBackgroundOpenAgainWhenTheScreenIsBack() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("a", "b"))
    runCurrent()
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    f.tail.stop()
    runCurrent()
    // Closed on purpose: no state turns to a failure, nothing is opened meanwhile.
    advanceTimeBy(300_000)
    assertEquals(2, f.opens.size)
    assertTrue(f.tail.states.value.values.all { it == TailState.Live })
    f.tail.reopen(all = true)
    assertTrue(f.tail.states.value.values.all { it is TailState.Reconnecting })
    runCurrent()
    assertEquals(4, f.opens.size)
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertTrue(f.tail.states.value.values.all { it == TailState.Live })
    assertEquals(0, f.tail.reconnected.value?.away)
  }

  @Test
  fun aRetryOfABrokenStreamDoesNotWaitForItsBackoff() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    repeat(4) { i ->
      f.opens[i].close(IOException("refused"))
      runCurrent()
      advanceTimeBy(backoffMs(i + 1) + 1)
    }
    f.opens[4].close(IOException("refused"))
    runCurrent()
    val opened = f.opens.size
    f.tail.reopen(all = false)
    runCurrent()
    assertEquals(opened + 1, f.opens.size)
  }

  @Test
  fun anEmptyStreamThatClosesSettlesOnItsEnd() = runTest {
    // The demo's kernel log: an empty answer that closes at once.
    val f = Fixture(this, t0, closedEnds = true)
    f.tail.start(listOf("talos"))
    runCurrent()
    assertEquals(false, f.tail.settled.value)
    f.opens[0].close()
    runCurrent()
    assertEquals(TailState.Ended(TailEnd.Closed), f.tail.states.value["talos"])
    assertTrue(f.tail.settled.value)
    assertTrue(f.screen.isEmpty())
  }

  @Test
  fun aQuietStreamSettlesOnceItHasStayedOpen() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    assertEquals(false, f.tail.settled.value)
    advanceTimeBy(LiveTail.HEALTHY_MS + 1)
    assertTrue(f.tail.settled.value)
    assertEquals(TailState.Live, f.tail.states.value["web"])
  }

  @Test
  fun anotherNetworkOpensEveryStreamAgainFromItsLastLine() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // The stream hangs on the network that went away: it never fails by itself.
    f.tail.reopen(all = true, force = true)
    runCurrent()
    assertEquals(2, f.opens.size)
    assertEquals(t0.plusSeconds(1), f.sinces[1])
    f.opens[1].send(line(1, "a"))
    f.opens[1].send(line(5, "b"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(listOf("a", "b"), f.screen.map { it.text })
    assertEquals(TailState.Live, f.tail.states.value["web"])
  }

  @Test
  fun aStreamWhoseServerDoesNotAnswerIsNotTakenAsBack() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // The network went away: the new connection hangs and never answers.
    f.answers = false
    f.tail.reopen(all = true, force = true)
    runCurrent()
    advanceTimeBy(30_000)
    assertTrue(f.tail.states.value["web"] is TailState.Reconnecting)
    assertNull(f.tail.reconnected.value)
  }

  @Test
  fun resumeWithTimesDropsWhatWasShown() {
    val shown = listOf(line(1, "a"), line(2, "b"), line(2, "c"))
    val resume = Resume(shown, timed = true)
    assertEquals(emptyList<LogLine>(), resume.take(line(1, "a")))
    assertEquals(emptyList<LogLine>(), resume.take(line(2, "c")))
    assertEquals(listOf(line(2, "d")), resume.take(line(2, "d")))
    assertEquals(listOf(line(3, "e")), resume.take(line(3, "e")))
  }

  @Test
  fun resumeWithoutTimesDropsTheReplayUpToTheLastLinesShown() {
    fun plain(t: String) = LogLine(null, t)
    val resume = Resume(listOf("1", "2", "3", "4").map(::plain), timed = false)
    val out = listOf("1", "2", "3", "4", "5", "6").flatMap { resume.take(plain(it)) } + resume.settle()
    assertEquals(listOf("5", "6"), out.map { it.text })
    // A replay that no longer holds them: more was written while away than it replays. All of it is new.
    val gap = Resume(listOf("1", "2", "3").map(::plain), timed = false)
    val held = listOf("7", "8").flatMap { gap.take(plain(it)) }
    assertEquals(emptyList<LogLine>(), held)
    assertEquals(listOf("7", "8"), gap.settle().map { it.text })
  }

  @Test
  fun resumeWithTimesDropsReplayedLinesWithoutTime() {
    // A continuation line (a stack trace's) has no time of its own: it goes with the line before it.
    val cont = LogLine(null, "    at Foo.bar(Foo.kt:1)")
    val shown = listOf(line(1, "panic"), cont, line(2, "b"))
    val resume = Resume(shown, timed = true)
    assertEquals(listOf("c"), listOf(line(1, "panic"), cont, line(2, "b"), line(3, "c")).flatMap { resume.take(it) }.map { it.text })
    // One written after the last line shown was not shown: it stays.
    val after = Resume(listOf(line(1, "a"), line(2, "b")), timed = true)
    assertEquals(listOf("    at Foo.bar(Foo.kt:1)", "c"), listOf(line(1, "a"), line(2, "b"), cont, line(3, "c")).flatMap { after.take(it) }.map { it.text })
  }

  @Test
  fun aClearedLogDeliversNothingToTheNextOne() = runTest {
    // Another container, run or pod is shown while lines of the old streams wait in the batch.
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "old container"))
    runCurrent()
    f.tail.clear()
    f.screen.clear()
    f.tail.start(listOf("web"))
    runCurrent()
    advanceTimeBy(LiveTail.BATCH_MS + 50)
    assertEquals(emptyList<String>(), f.screen.map { it.text })
  }

  @Test
  fun forcedReopenDoesNotDoubleALineStillInTheBatch() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    f.opens[0].send(line(2, "b"))
    runCurrent()
    // "b" is sent but not delivered yet (the batch window) when the network changes.
    f.tail.reopen(all = true, force = true)
    runCurrent()
    f.opens[1].send(line(1, "a"))
    f.opens[1].send(line(2, "b"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(listOf("a", "b"), f.screen.map { it.text })
  }

  @Test
  fun aQuietSourceKeepsItsResumePointWhenItsLinesLeaveTheScreen() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // A noisy pod next to it pushes its only line out of the lines kept.
    f.screen.clear()
    f.opens[0].close(IOException("reset"))
    runCurrent()
    advanceTimeBy(backoffMs(1) + 1)
    assertEquals(t0.plusSeconds(1), f.sinces[1])
    f.opens[1].send(line(1, "a"))
    f.opens[1].send(line(2, "b"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(listOf("b"), f.screen.map { it.text })
  }

  @Test
  fun nothingOpensWhileTheScreenIsAway() = runTest {
    val f = Fixture(this, t0)
    f.tail.stop()
    // The first load ends in the background, and a pod joins meanwhile.
    f.tail.start(listOf("web"))
    f.tail.add("web-2")
    runCurrent()
    advanceTimeBy(60_000)
    assertEquals(0, f.opens.size)
    f.tail.reopen(all = true)
    runCurrent()
    assertEquals(2, f.opens.size)
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertTrue(f.tail.states.value.values.all { it == TailState.Live })
  }

  @Test
  fun aFailedPodWhoseContainerRunsNowStreamsAgain() = runTest {
    // A pod joined while its image was pulling: its log was refused until its attempts ran out.
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    repeat(LiveTail.ATTEMPTS + 1) { i ->
      f.opens[i].close(IOException("container is waiting to start"))
      runCurrent()
      if (i < LiveTail.ATTEMPTS) advanceTimeBy(backoffMs(i + 1) + 1)
    }
    val failed = f.tail.states.value["web"]
    assertTrue(failed is TailState.Failed)
    val waiting = ContainerStatus(name = "app", state = ContainerState(waiting = StateWaiting("ContainerCreating")))
    val running = ContainerStatus(name = "app", state = ContainerState(running = StateRunning("2026-12-09T05:52:00Z")))
    assertFalse(reopens(failed, waiting, null))
    assertFalse(reopens(TailState.Live, running, null))
    assertTrue(reopens(failed, running, null))
    // Opened again once per start of the container: a stream that fails on a running container stays failed.
    assertFalse(reopens(failed, running, "2026-12-09T05:52:00Z"))
    f.tail.revive("web")
    runCurrent()
    f.opens.last().send(line(1, "started"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(TailState.Live, f.tail.states.value["web"])
    assertEquals(listOf("started"), f.screen.map { it.text })
  }

  @Test
  fun aContainerThatHasNotStartedIsWaitedForHoweverLongItTakes() = runTest {
    val f = Fixture(this, t0, end = StartWait("own-data", null))
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].close(IOException("container is waiting to start: PodInitializing"))
    runCurrent()
    assertEquals(TailState.Waiting(StartWait("own-data", null)), f.tail.states.value["web"])
    // Far past the attempts of a broken stream, nothing is asked again; nor when the screen comes back.
    advanceTimeBy(600_000)
    f.tail.stop()
    f.tail.reopen(all = true)
    runCurrent()
    assertEquals(1, f.opens.size)
    // The next init container took over, and cannot start.
    f.tail.waits("web", StartWait("migrate", "ImagePullBackOff"))
    assertEquals(TailState.Waiting(StartWait("migrate", "ImagePullBackOff")), f.tail.states.value["web"])
    f.end = null
    f.tail.revive("web")
    runCurrent()
    f.opens[1].send(line(1, "started"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(TailState.Live, f.tail.states.value["web"])
    assertEquals(listOf("started"), f.screen.map { it.text })
    // It never was live before: no reconnect to tell. A stream that runs is not put back to waiting.
    assertNull(f.tail.reconnected.value)
    f.tail.waits("web", StartWait(null, null))
    assertEquals(TailState.Live, f.tail.states.value["web"])
  }

  @Test
  fun theLastRowSaysWhatAContainerWaitsFor() {
    val waiting = TailState.Waiting(StartWait("own-data", null))
    assertEquals(TailStatus.Waiting(StartWait("own-data", null)), tailStatus(mapOf("web/app" to waiting), paused = false, lastLineAt = null, reconnected = null, now = t0, lines = false))
    assertEquals(
      TailStatus.Pods(1, 2, listOf("web/app" to waiting)),
      tailStatus(mapOf("web/app" to waiting, "web/own-data" to TailState.Live), paused = false, lastLineAt = null, reconnected = null, now = t0, lines = true),
    )
  }

  @Test
  fun anInitContainerThatEndedWellIsNotCounted() {
    val done = TailState.Ended(TailEnd.Exited(0, t0))
    val failed = TailState.Ended(TailEnd.Exited(1, t0))
    val inits = setOf("own-data")
    assertEquals(mapOf("web/app" to TailState.Live), counted(mapOf("web/app" to TailState.Live, "web/own-data" to done), inits))
    val broken = mapOf("web/app" to TailState.Live, "web/own-data" to failed)
    assertEquals(broken, counted(broken, inits))
    // Read alone, its end is what the row says.
    assertEquals(mapOf("web/own-data" to done), counted(mapOf("web/own-data" to done), inits))
  }

  @Test
  fun aStreamThatEndedWithItsContainerOpensAgainOnceItRunsAgain() {
    // The container exited and restarted before the first read of the pods: the restart count never changed.
    val exited = TailState.Ended(TailEnd.Exited(1, t0))
    val running = ContainerStatus(name = "app", restartCount = 1, state = ContainerState(running = StateRunning("2026-12-09T05:51:04Z")))
    val crashLooping = ContainerStatus(name = "app", restartCount = 1, state = ContainerState(waiting = StateWaiting("CrashLoopBackOff")))
    assertTrue(reopens(exited, running, null))
    assertFalse(reopens(exited, crashLooping, null))
    assertFalse(reopens(TailState.Ended(TailEnd.Deleted), running, null))
  }

  @Test
  fun aQuietStreamWithoutPingOpensAgainQuietly() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // Over HTTP/1.1 nothing came for a while: the stream ends as idle.
    f.opens[0].close(StreamIdleException(120_000))
    runCurrent()
    assertEquals(TailState.Live, f.tail.states.value["web"])
    assertEquals(2, f.opens.size)
    assertEquals(t0.plusSeconds(1), f.sinces[1])
    assertNull(f.tail.reconnected.value)
  }

  /** A Talos service log with RFC 3339 times whose last line shown is a stack trace's, the same trace written earlier. */
  @Test
  fun resumeAfterARepeatedTraceDoesNotReplayTheLinesBetween() {
    val trace = listOf(cont("    at A"), cont("    at B"), cont("    at C"))
    val shown = listOf(line(1, "panic")) + trace + line(2, "x") + line(3, "panic") + trace
    val resume = Resume(shown, timed = false)
    val out = (shown + line(4, "new")).flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("new"), out.map { it.text })
  }

  /** A pod whose log was empty at the load, or not started yet, follows on from its container's start. */
  @Test
  fun aSourceWithNoLineYetResumesFromItsStart() = runTest {
    val opens = ArrayList<Channel<LogLine>>()
    val sinces = ArrayList<Instant?>()
    val tail =
      LiveTail(
        backgroundScope,
        open = { _, since, answered ->
          sinces += since
          answered()
          Channel<LogLine>(Channel.UNLIMITED).also { opens += it }.consumeAsFlow()
        },
        ended = { _, _ -> null },
        describe = { failure },
        shown = { emptyList() },
        deliver = {},
        clock = { t0.plusMillis(testScheduler.currentTime) },
        startOf = { t0.minusSeconds(30) },
      )
    tail.start(listOf("web"))
    runCurrent()
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    opens[0].close(IOException("Software caused connection abort"))
    runCurrent()
    advanceTimeBy(backoffMs(1) + 1)
    assertEquals(2, opens.size)
    // Lines written while the stream was down come only with a time to read from.
    assertEquals(listOf(t0.minusSeconds(30), t0.minusSeconds(30)), sinces)
  }

  @Test
  fun aCleanCloseOfAQuietStreamOpensAgainQuietly() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // A proxy in front of the API server closes a connection quiet for a minute, without an error.
    advanceTimeBy(60_000)
    f.opens[0].close()
    runCurrent()
    assertEquals(TailState.Live, f.tail.states.value["web"])
    assertEquals(2, f.opens.size)
    assertEquals(t0.plusSeconds(1), f.sinces[1])
    assertNull(f.tail.reconnected.value)
  }

  @Test
  fun aStreamClosedRightAfterOpeningStillCountsItsAttempts() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // Lines came a moment ago: a close now is no idle timeout.
    f.opens[0].close()
    runCurrent()
    assertTrue(f.tail.states.value["web"] is TailState.Reconnecting)
  }

  @Test
  fun resumeWithoutTimesFollowsOnFromTheLastCopyOfItsAnchor() {
    fun plain(t: String) = LogLine(null, t)
    val shown = listOf(plain("ok"), plain("ok"), plain("ok"))
    val resume = Resume(shown, timed = false)
    // The same three lines came earlier in the replay too.
    val replay = listOf(plain("ok"), plain("ok"), plain("ok"), plain("x"), plain("ok"), plain("ok"), plain("ok"), plain("new"))
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("new"), out.map { it.text })
  }

  @Test
  fun aRunningContainerWithoutAStartIsRevivedOnce() {
    val failed = TailState.Failed(t0, failure)
    val running = ContainerStatus(name = "app", state = ContainerState(running = StateRunning(null)))
    assertTrue(reopens(failed, running, null))
    assertFalse(reopens(failed, running, revivedFor(running)))
  }

  @Test
  fun backoffDoubles() {
    assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L), (1..5).map(::backoffMs))
  }

  @Test
  fun theRowSaysHowTheStreamsStand() {
    val now = t0.plusSeconds(60)
    assertNull(tailStatus(emptyMap(), paused = false, lastLineAt = null, reconnected = null, now = now, lines = true))
    val live = mapOf("a" to TailState.Live, "b" to TailState.Live)
    assertEquals(TailStatus.Live(t0, lines = true), tailStatus(live, false, t0, null, now, lines = true))
    assertEquals(TailStatus.Paused, tailStatus(live, true, t0, null, now, lines = true))
    // Paused and down: the row says down, so a paused log is never taken for a broken one, or the reverse.
    assertEquals(TailStatus.Failed(failure), tailStatus(mapOf("a" to TailState.Failed(t0, failure)), true, t0, null, now, lines = true))
    assertEquals(TailStatus.Reconnected(2), tailStatus(live, false, t0, Reconnected(now.minusSeconds(1), 2), now, lines = true))
    assertEquals(TailStatus.Live(t0, lines = true), tailStatus(live, false, t0, Reconnected(now.minusSeconds(10), 2), now, lines = true))
    val oneDown = mapOf("a" to TailState.Live, "b" to TailState.Ended(TailEnd.Deleted))
    assertEquals(TailStatus.Pods(1, 2, listOf("b" to TailState.Ended(TailEnd.Deleted))), tailStatus(oneDown, false, t0, null, now, lines = true))
    assertEquals(TailStatus.Reconnecting(t0), tailStatus(mapOf("a" to TailState.Reconnecting(t0, 1)), false, t0, null, now, lines = true))
    assertEquals(TailStatus.Failed(failure), tailStatus(mapOf("a" to TailState.Failed(t0, failure)), false, t0, null, now, lines = true))
    assertEquals(TailStatus.Ended(TailEnd.Exited(1, t0)), tailStatus(mapOf("a" to TailState.Ended(TailEnd.Exited(1, t0))), false, t0, null, now, lines = true))
  }

  @Test
  fun aLiveRowNeverSaysNoLinesOverLinesShown() {
    val live = mapOf("a" to TailState.Live)
    val now = t0.plusSeconds(60)
    // The log was read before its stream opened, and the stream has sent nothing since.
    val waiting = tailStatus(live, false, lastLineAt = null, reconnected = null, now = now, lines = true) as TailStatus.Live
    assertEquals(R.string.tail_live_waiting, liveText(waiting))
    assertEquals(R.string.tail_live, liveText(tailStatus(live, false, lastLineAt = null, reconnected = null, now = now, lines = false) as TailStatus.Live))
    assertEquals(R.string.tail_live_ago, liveText(tailStatus(live, false, lastLineAt = t0, reconnected = null, now = now, lines = true) as TailStatus.Live))
  }

  @Test
  fun anotherLogForgetsTheLastLineOfTheOneBefore() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertTrue(f.tail.lastLineAt.value != null)
    f.tail.start(listOf("web"))
    assertNull(f.tail.lastLineAt.value)
  }

  @Test
  fun onlyAPersonTurnsFollowingOff() {
    val following = LogsUiState(follow = true, lines = listOf(line(1, "a")))
    val got = following.received(listOf(line(2, "b")), 100)
    assertTrue(got.follow)
    assertEquals(listOf("a", "b"), got.lines.map { it.text })
    val paused = following.paused().received(listOf(line(2, "b")), 100)
    assertEquals(listOf("a"), paused.lines.map { it.text })
    assertEquals(1, paused.held.size)
    val again = paused.followed(100)
    assertTrue(again.follow)
    assertEquals(listOf("a", "b"), again.lines.map { it.text })
    assertTrue(again.held.isEmpty())
  }

  @Test
  fun markersTakeTheirPlaceAmongTheLinesByTime() {
    val lines = listOf(LogLine(null, "a", t0.plusSeconds(1), source = "web-1"), LogLine(null, "b", t0.plusSeconds(5), source = "web-1"))
    val joined = LogMarker.line("web-2", LogMarker.Joined, t0.plusSeconds(3))
    val merged = LogLine.insertAll(lines, listOf(joined))
    assertEquals(listOf("a", "", "b"), merged.map { it.text })
    assertEquals(LogMarker.Joined, merged[1].marker)
    // Copy and share take what pods wrote only.
    assertEquals("a\nb", LogExport.text(merged.filter { it.marker == null }, tagged = false).lines().joinToString("\n") { it.substringAfterLast(' ') })
  }

  /** A Talos log: each opening asks for the new lines ([opens]) and reads the recent ones ([read] answers the next read). */
  private class Service(scope: TestScope, start: Instant, drifting: Boolean = false) {
    val opens = ArrayList<Channel<LogLine>>()
    val reads = ArrayList<CompletableDeferred<List<LogLine>>>()
    val screen = ArrayList<LogLine>()
    val batches = ArrayList<List<LogLine>>()
    val tail =
      LiveTail(
        scope.backgroundScope,
        open = { _, _, _ -> Channel<LogLine>(Channel.UNLIMITED).also { opens += it }.consumeAsFlow() },
        ended = { _, _ -> null },
        describe = { ReadFailure(FailureKind.NO_ANSWER, raw("no answer"), raw("no answer")) },
        shown = { screen.toList() },
        deliver = {
          batches += it
          screen += it
        },
        clock = { start.plusMillis(scope.testScheduler.currentTime) },
        replay = { CompletableDeferred<List<LogLine>>().also { reads += it }.await() },
        drifting = drifting,
      )

    /** The last read asked for answers [lines]. */
    fun read(lines: List<LogLine>) {
      reads.last().complete(lines)
    }

    /** The stream of the last opening breaks; the next opening comes after its backoff. */
    suspend fun TestScope.breakAndReopen() {
      opens.last().close(IOException("reset"))
      runCurrent()
      advanceTimeBy(backoffMs(1) + 1)
    }
  }

  private fun plain(t: String) = LogLine(null, t)

  /** A log read again from inside a trace shown long before: its frames come before the first line with a time. */
  @Test
  fun aReplayStartingInsideAnOldTraceDoesNotShowItsFramesAgain() {
    val shown = listOf(line(1, "panic"), cont("    at A"), cont("    at B"), line(2, "x"), line(3, "y"))
    val resume = Resume(shown, timed = true)
    val replay = listOf(cont("    at B"), line(2, "x"), line(3, "y"), line(4, "new"))
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("new"), out.map { it.text })
  }

  /** A service's replay that starts inside the last lines shown does not hold them all: it shows whole, after a marker. */
  @Test
  fun aReplayStartingInsideTheLastLinesShownIsShownWhole() {
    val resume = Resume(listOf(plain("a"), plain("b"), plain("c")), timed = false)
    val out = listOf(plain("b"), plain("c"), plain("n1"), plain("n2")).flatMap { resume.take(it) }
    assertEquals(emptyList<LogLine>(), out)
    assertFalse(resume.matched)
    assertEquals(listOf("b", "c", "n1", "n2"), resume.settle().map { it.text })
  }

  /**
   * A kernel message as Talos 1.14 formats it: go-kmsg stamps it boot time + its monotonic clock,
   * boot time being `now - floor(uptime)`, so each read adds its own fraction of a second [skewMs].
   */
  private fun kmsg(monoMs: Long, text: String, skewMs: Long): LogLine =
    LogLine.parseDmesg("kern:    info: [${t0.plusMillis(monoMs + skewMs)}]: $text", ZoneOffset.UTC, LocalDate.of(2026, 12, 9))

  /** The stream read the kernel buffer with 0.2 s of fraction, the replay with 0.6 s: the last lines shown are found by their text. */
  @Test
  fun aKernelReplayReadWithAnotherBootFractionShowsNothingTwice() {
    val shown = listOf(kmsg(10_000, "eth0: link up", 200), kmsg(10_050, "eth0: carrier on", 200))
    val resume = Resume(shown, timed = false, drifting = true)
    val replay = listOf(kmsg(10_000, "eth0: link up", 600), kmsg(10_050, "eth0: carrier on", 600), kmsg(12_000, "new", 600))
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("kern.info  new"), out.map { it.text })
    assertTrue(resume.matched)
  }

  /** The other way, 0.6 s then 0.2 s: a message written 0.2 s after the last one shown reads older than it, and is kept. */
  @Test
  fun aKernelReplayReadWithASmallerBootFractionLosesNothing() {
    val shown = listOf(kmsg(10_000, "eth0: link up", 600))
    val resume = Resume(shown, timed = false, drifting = true)
    val replay = listOf(kmsg(10_000, "eth0: link up", 200), kmsg(10_200, "eth0: carrier on", 200))
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("kern.info  eth0: carrier on"), out.map { it.text })
  }

  /** The last 3 lines shown appear last at the end of the replay, overlapping an earlier copy: nothing follows them. */
  @Test
  fun aReplayEndingInARunOfTheSameLineShowsNothingTwice() {
    val shown = listOf("a", "r", "r", "r", "r").map(::plain)
    val resume = Resume(shown, timed = false)
    val out = shown.flatMap { resume.take(it) } + resume.settle()
    assertEquals(emptyList<String>(), out.map { it.text })
  }

  /** A klog line as a Talos service writes it: its time is in what was written, the same at every read. */
  private fun klog(hms: String, text: String) = LogLine(hms, text)

  /** A busy service writes its last 3 lines shown again while the stream is down: the copy shown is found by its time too, nothing is dropped. */
  @Test
  fun aServiceThatWritesItsLastLinesAgainWhileAwayDropsNothing() {
    val block = listOf("housekeeping start", "pods synced", "housekeeping end")
    val shown = listOf(klog("10:00:00", "probe ok")) + block.map { klog("10:00:01", it) }
    val resume = Resume(shown, timed = false)
    val away = listOf(klog("10:00:05", "probe ok")) + block.map { klog("10:00:11", it) } + klog("10:00:12", "new")
    val out = (shown + away).flatMap { resume.take(it) } + resume.settle()
    assertEquals(away.map { it.text }, out.map { it.text })
    assertTrue(resume.matched)
  }

  /** One pod of two breaks, then turns out deleted at its next opening: nothing came back, so no "Reconnected". */
  @Test
  fun aStreamThatEndsWhileReconnectingSaysNoReconnect() = runTest {
    val f = Fixture(this, t0)
    f.tail.start(listOf("web-a", "web-b"))
    runCurrent()
    f.opens[0].send(line(1, "a"))
    f.opens[1].send(line(1, "b"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // The pod is being deleted: its stream breaks, and it is not gone yet.
    f.opens[0].close(IOException("reset"))
    runCurrent()
    assertTrue(f.tail.states.value["web-a"] is TailState.Reconnecting)
    f.end = TailEnd.Deleted
    advanceTimeBy(backoffMs(1) + 1)
    f.opens[2].close()
    runCurrent()
    assertEquals(TailState.Ended(TailEnd.Deleted), f.tail.states.value["web-a"])
    assertEquals(TailState.Live, f.tail.states.value["web-b"])
    assertNull(f.tail.reconnected.value)
  }

  /** A link flaps twice: the last 3 lines shown are written again while away, after another message; the copy shown is found by its time, nothing between is lost. */
  @Test
  fun aKernelSequenceWrittenAgainWhileAwayKeepsTheLinesBetween() {
    val flap = listOf("eth0: link down", "eth0: link up", "eth0: carrier on")
    val shown = flap.mapIndexed { i, t -> kmsg(10_000L + i * 100, t, 200) }
    val resume = Resume(shown, timed = false, drifting = true)
    val replay =
      flap.mapIndexed { i, t -> kmsg(10_000L + i * 100, t, 600) } +
        kmsg(12_000, "nf_conntrack: table full", 600) +
        flap.mapIndexed { i, t -> kmsg(15_000L + i * 100, t, 600) } +
        kmsg(16_000, "new", 600)
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("nf_conntrack: table full") + flap + "new", out.map { it.text.removePrefix("kern.info  ") })
  }

  /** The node's clock was stepped while away (NTP): every kernel time moved, no copy is near, and the replay shows whole after the marker. */
  @Test
  fun aKernelReplayAfterAClockStepShowsWholeAfterTheMarker() {
    val shown = listOf(kmsg(10_000, "eth0: link up", 200), kmsg(10_050, "eth0: carrier on", 200))
    val resume = Resume(shown, timed = false, drifting = true)
    val replay = listOf(kmsg(10_000, "eth0: link up", 30_600), kmsg(10_050, "eth0: carrier on", 30_600), kmsg(12_000, "new", 30_600))
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(replay.map { it.text }, out.map { it.text })
    assertFalse(resume.matched)
  }

  /** The kernel buffer wrapped while away: the copy shown is gone, and a later copy of its text does not hide what comes before it. */
  @Test
  fun aKernelBufferWrappedWhileAwayShowsWholeAfterTheMarker() {
    val flap = listOf("eth0: link down", "eth0: link up", "eth0: carrier on")
    val shown = flap.mapIndexed { i, t -> kmsg(10_000L + i * 100, t, 200) }
    val resume = Resume(shown, timed = false, drifting = true)
    val replay =
      listOf(kmsg(12_000, "nf_conntrack: table full", 600)) +
        flap.mapIndexed { i, t -> kmsg(15_000L + i * 100, t, 600) } +
        kmsg(16_000, "new", 600)
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("nf_conntrack: table full") + flap + "new", out.map { it.text.removePrefix("kern.info  ") })
    assertFalse(resume.matched)
  }

  /** The clock stepped while away and the last lines shown were written again: no copy is near, and nothing between them is dropped. */
  @Test
  fun aKernelClockStepWithARepeatKeepsTheLinesBetween() {
    val flap = listOf("eth0: link down", "eth0: link up", "eth0: carrier on")
    val shown = flap.mapIndexed { i, t -> kmsg(10_000L + i * 100, t, 200) }
    val resume = Resume(shown, timed = false, drifting = true)
    val replay =
      flap.mapIndexed { i, t -> kmsg(10_000L + i * 100, t, 30_600) } +
        kmsg(12_000, "nf_conntrack: table full", 30_600) +
        flap.mapIndexed { i, t -> kmsg(15_000L + i * 100, t, 30_600) } +
        kmsg(16_000, "new", 30_600)
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(flap + "nf_conntrack: table full" + flap + "new", out.map { it.text.removePrefix("kern.info  ") })
    assertFalse(resume.matched)
  }

  /** klog writes microseconds: lines written again in the second of the last ones shown, after them, are kept. */
  @Test
  fun klogLinesWrittenAgainInTheSecondOfTheLastShownAreKept() {
    fun k(us: String, text: String) = LogLine.parseService("I1209 10:00:$us    1234 $text")
    val shown = listOf(k("00.100000", "a.go:1] A"), k("00.200000", "b.go:1] B"), k("00.300000", "c.go:1] C"))
    val resume = Resume(shown, timed = false)
    val away = listOf(k("00.400000", "d.go:1] D"), k("00.500000", "a.go:1] A"), k("00.600000", "b.go:1] B"), k("00.700000", "c.go:1] C"), k("01.000000", "e.go:1] E"))
    val out = (shown + away).flatMap { resume.take(it) } + resume.settle()
    assertEquals(away.map { it.text }, out.map { it.text })
  }

  /** The same for Go log with microseconds (log.Lmicroseconds). */
  @Test
  fun goLogLinesWrittenAgainInTheSecondOfTheLastShownAreKept() {
    fun g(us: String, text: String) = LogLine.parseService("2026/12/09 10:00:$us $text")
    val shown = listOf(g("00.100000", "A"), g("00.200000", "B"), g("00.300000", "C"))
    val resume = Resume(shown, timed = false)
    val away = listOf(g("00.400000", "D"), g("00.500000", "A"), g("00.600000", "B"), g("00.700000", "C"), g("01.000000", "E"))
    val out = (shown + away).flatMap { resume.take(it) } + resume.settle()
    assertEquals(away.map { it.text }, out.map { it.text })
  }

  /** A Go log clock that does not read is compared as written, the same at every read: still found. */
  @Test
  fun anUnreadableGoLogClockStillMatches() {
    fun g(hms: String, text: String) = LogLine.parseService("2026/12/09 $hms $text")
    val shown = listOf(g("25:61:61", "A"), g("25:61:61", "B"), g("25:61:61", "C"))
    val resume = Resume(shown, timed = false)
    val out = (shown + g("25:61:62", "new")).flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("new"), out.map { it.text })
  }

  /** Pods whose streams are told apart by source: [last] is the newest opening of one. */
  private class Pods(scope: TestScope, start: Instant) {
    val opens = ArrayList<Pair<String, Channel<LogLine>>>()
    var end: TailEnd? = null
    val screen = ArrayList<LogLine>()
    val tail =
      LiveTail(
        scope.backgroundScope,
        open = { source, _, answered ->
          answered()
          Channel<LogLine>(Channel.UNLIMITED).also { opens += source to it }.consumeAsFlow()
        },
        ended = { _, _ -> end },
        describe = { ReadFailure(FailureKind.NO_ANSWER, raw("no answer"), raw("no answer")) },
        shown = { s -> screen.filter { it.source == s } },
        deliver = { screen += it },
        clock = { start.plusMillis(scope.testScheduler.currentTime) },
      )

    fun last(source: String) = opens.last { it.first == source }.second
  }

  /** One pod came back while another reconnected, then both ended: no stream is back, so a later end says no "Reconnected". */
  @Test
  fun noReconnectIsToldLongAfterOneThatEndedWithNothingLive() = runTest {
    val f = Pods(this, t0)
    f.tail.start(listOf("a", "b"))
    runCurrent()
    f.last("a").send(LogLine(null, "a1", t0.plusSeconds(1), source = "a"))
    f.last("b").send(LogLine(null, "b1", t0.plusSeconds(1), source = "b"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // The network changes: both open again. b keeps failing; a comes back.
    f.last("b").close(IOException("reset"))
    f.last("a").close(IOException("reset"))
    runCurrent()
    advanceTimeBy(backoffMs(1) + 1)
    f.last("b").close(IOException("refused"))
    runCurrent()
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    assertEquals(TailState.Live, f.tail.states.value["a"])
    assertTrue(f.tail.states.value["b"] is TailState.Reconnecting)
    assertNull(f.tail.reconnected.value)
    // a's container exits, then b's: nothing is live, and no reconnect was told.
    f.end = TailEnd.Exited(1, null)
    f.last("a").close()
    runCurrent()
    // b's third opening (2 s after its second failure), closed before it settles.
    advanceTimeBy(801)
    f.last("b").close()
    runCurrent()
    assertTrue(f.tail.states.value["a"] is TailState.Ended)
    assertTrue(f.tail.states.value["b"] is TailState.Ended)
    assertNull(f.tail.reconnected.value)
    // Both containers run again (crash loop): revived, first openings, no reconnect.
    f.end = null
    f.tail.revive("a")
    f.tail.revive("b")
    runCurrent()
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // a exits again: no stream came back since.
    f.end = TailEnd.Exited(1, null)
    f.last("a").close()
    runCurrent()
    assertNull(f.tail.reconnected.value)
  }

  /**
   * Two containers of one pod, each on its stream (`pod/container`), as a pod's log of all
   * containers reads them: one that breaks opens again from its own last line, and a line of the
   * other container at the same second is neither dropped nor doubled.
   */
  @Test
  fun eachContainerOfAPodResumesFromItsOwnLastLine() = runTest {
    val opens = ArrayList<Pair<String, Channel<LogLine>>>()
    val sinces = HashMap<String, Instant?>()
    val screen = ArrayList<LogLine>()
    fun line(container: String, s: Long, text: String) = LogLine(null, text, t0.plusSeconds(s), container = container)
    val tail =
      LiveTail(
        backgroundScope,
        open = { source, since, answered ->
          sinces[source] = since
          answered()
          Channel<LogLine>(Channel.UNLIMITED).also { opens += source to it }.consumeAsFlow()
        },
        ended = { _, _ -> null },
        describe = { failure },
        shown = { key -> screen.filter { LogStream("web-1", it.container).key == key } },
        deliver = { screen += it },
        clock = { t0.plusMillis(testScheduler.currentTime) },
      )
    fun last(source: String) = opens.last { it.first == source }.second
    tail.start(listOf("web-1/app", "web-1/proxy"))
    runCurrent()
    last("web-1/app").send(line("app", 1, "a1"))
    last("web-1/proxy").send(line("proxy", 1, "p1"))
    last("web-1/app").send(line("app", 2, "a2"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    last("web-1/proxy").close(IOException("reset"))
    runCurrent()
    assertTrue(tail.states.value["web-1/proxy"] is TailState.Reconnecting)
    assertEquals(TailState.Live, tail.states.value["web-1/app"])
    advanceTimeBy(backoffMs(1) + 1)
    // From the second of proxy's own last line, not app's newer one.
    assertEquals(t0.plusSeconds(1), sinces["web-1/proxy"])
    last("web-1/proxy").send(line("proxy", 1, "p1"))
    last("web-1/proxy").send(line("proxy", 2, "p2"))
    advanceTimeBy(LiveTail.SETTLE_MS + 200)
    // Each line once, p1 of proxy not shown twice and a2 of app at a later second kept.
    assertEquals(listOf("a1", "a2", "p1", "p2"), screen.map { it.text }.sorted())
    assertEquals(1, tail.reconnected.value?.away)
  }

  @Test
  fun aPodWhoseContainersAllEndedShowsTheOneThatEndedInError() {
    val ok = TailState.Ended(TailEnd.Exited(0, t0))
    val bad = TailState.Ended(TailEnd.Exited(1, t0))
    // Whichever comes first, a container that failed marks its pod.
    assertEquals(bad, podState(mapOf("job-a/uploader" to ok, "job-a/report" to bad), "job-a"))
    assertEquals(ok, podState(mapOf("job-a/uploader" to ok, "job-a/report" to ok), "job-a"))
    // One still live: no mark.
    assertNull(podState(mapOf("job-a/uploader" to ok, "job-a/report" to TailState.Live), "job-a"))
    assertTrue(endedWell(TailEnd.Exited(0, null)))
    assertFalse(endedWell(TailEnd.Exited(1, null)))
  }

  /** A pod's log opened on the lines read: its stream, from the second of the last one, adds only what follows. */
  @Test
  fun theFirstStreamOfAReadLogNeitherRepeatsNorLosesALine() = runTest {
    val f = Fixture(this, t0)
    // The bounded read the log opened on, its last second holding two lines.
    f.screen += listOf(line(1, "a"), line(2, "b"), line(2, "c"))
    f.tail.start(listOf("web"))
    runCurrent()
    assertEquals(t0.plusSeconds(2), f.sinces[0])
    // The server sends that second again, then a line written while the read was on its way, then live ones.
    listOf(line(2, "b"), line(2, "c"), line(2, "d"), line(3, "e")).forEach { f.opens[0].send(it) }
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals(listOf("a", "b", "c", "d", "e"), f.screen.map { it.text })
    assertEquals(1, f.batches.size)
  }


  /** The log opens on the read of its recent lines, in one batch once the read ends, whatever came meanwhile on the stream. */
  @Test
  fun aTalosLogOpensOnItsReadInOneBatch() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    assertEquals(1, f.opens.size)
    assertEquals(1, f.reads.size)
    advanceTimeBy(LiveTail.HEALTHY_MS + 500)
    assertFalse("a log waits for its read", f.tail.settled.value)
    f.read((0 until 2_035).map { plain("k$it") })
    // At once: a read drawn whole does not wait for a batch to gather.
    runCurrent()
    assertEquals(listOf((0 until 2_035).map { "k$it" }), f.batches.map { batch -> batch.map { it.text } })
    assertTrue(f.tail.settled.value)
    assertEquals(TailState.Live, f.tail.states.value["talos"])
    f.opens[0].send(plain("live"))
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals(listOf(plain("live")), f.batches.last())
  }

  /** A service's stream starts with the last lines the read ends with, and lines written between the two: each shows once. */
  @Test
  fun theStreamAndTheReadMeetWithNothingLostOrDoubled() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    // The stream answered first: its overlap, two lines written meanwhile, and a new one, before the read ended.
    (8..12).forEach { f.opens[0].send(plain("$it")) }
    f.opens[0].send(plain("13"))
    runCurrent()
    f.read((1..12).map { plain("$it") })
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals((1..13).map { "$it" }, f.screen.map { it.text })
    assertEquals(1, f.batches.size)
    // Its overlap may also come after the read ended.
    val g = Service(this, t0)
    g.tail.start(listOf("talos"))
    runCurrent()
    g.read((1..12).map { plain("$it") })
    runCurrent()
    (10..14).forEach { g.opens[0].send(plain("$it")) }
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals((1..14).map { "$it" }, g.screen.map { it.text })
  }

  /** The kernel's stream starts at its end: a line written between the two calls is in both, and shows once. */
  @Test
  fun aKernelLineWrittenBetweenTheTwoCallsShowsOnce() = runTest {
    val f = Service(this, t0, drifting = true)
    f.tail.start(listOf("talos"))
    runCurrent()
    val read = listOf(kmsg(10_000, "a", 200), kmsg(10_050, "b", 200))
    f.opens[0].send(kmsg(10_050, "b", 600))
    f.opens[0].send(kmsg(12_000, "c", 600))
    runCurrent()
    f.read(read)
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals(listOf("a", "b", "c"), f.screen.map { it.text.substringAfter("  ") })
  }

  /** A stream line that matches the read partway and stops is new once the seam waited, not held for good. */
  @Test
  fun aSeamThatStopsMidwayShowsWhatItHeld() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    f.read(listOf("a", "b", "a", "c").map(::plain))
    runCurrent()
    f.opens[0].send(plain("a"))
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals(listOf("a", "b", "a", "c"), f.screen.map { it.text })
    advanceTimeBy(LiveTail.SETTLE_MS + LiveTail.BATCH_MS)
    assertEquals(listOf("a", "b", "a", "c", "a"), f.screen.map { it.text })
  }

  /** Reopened, the read holds the last lines shown: only what follows them shows, and counts as written while away. */
  @Test
  fun aTalosReopenShowsOnlyWhatFollowsTheLastLinesShown() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    f.read((1..5).map { plain("$it") })
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    with(f) { breakAndReopen() }
    assertTrue(f.tail.states.value["talos"] is TailState.Reconnecting)
    f.read((1..6).map { plain("$it") })
    runCurrent()
    assertEquals((1..6).map { "$it" }, f.screen.map { it.text })
    // Back once its stream stayed open a moment.
    advanceTimeBy(LiveTail.SETTLE_MS + 10)
    assertEquals(TailState.Live, f.tail.states.value["talos"])
    assertEquals(1, f.tail.reconnected.value?.away)
  }

  /** A trace repeated in the log: the read is followed on from its last copy. */
  @Test
  fun aTalosReopenAfterARepeatedTraceShowsNothingTwice() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    val trace = listOf(cont("    at A"), cont("    at B"), cont("    at C"))
    val written = listOf(line(1, "panic")) + trace + line(2, "x") + line(3, "panic") + trace
    f.read(written)
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    with(f) { breakAndReopen() }
    f.read(written + line(4, "new"))
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals((written + line(4, "new")).map { it.text }, f.screen.map { it.text })
  }

  /** A read that no longer holds the last lines shown (more was written while away than it holds) shows whole, after a marker. */
  @Test
  fun aReadWithoutTheLastLinesShownComesAfterAMarker() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    f.read((1..3).map { plain("old$it") })
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    with(f) { breakAndReopen() }
    f.read((1..50).map { plain("away$it") })
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    val texts = f.screen.map { if (it.marker == LogMarker.Replayed) "↺" else it.text }
    assertEquals(listOf("old1", "old2", "old3", "↺") + (1..50).map { "away$it" }, texts)
    // The next reopen follows on from the lines, not the marker.
    f.tail.reopen(all = true, force = true)
    runCurrent()
    f.read((40..50).map { plain("away$it") } + plain("next"))
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals("next", f.screen.last().text)
    assertEquals(1, f.screen.count { it.text == "away50" })
  }

  /** The screen left while the read was on its way: back, the read opens the log, none of it written while away. */
  @Test
  fun aReadCutByTheScreenLeavingOpensTheLogWhenBack() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    f.tail.stop()
    runCurrent()
    f.tail.reopen(all = true)
    runCurrent()
    f.read((1..500).map { plain("$it") })
    advanceTimeBy(LiveTail.SETTLE_MS + 10)
    assertEquals((1..500).map { "$it" }, f.screen.map { it.text })
    // Nothing was shown before: no reconnect to tell.
    assertNull(f.tail.reconnected.value)
    assertEquals(TailState.Live, f.tail.states.value["talos"])
  }

  /** A read that fails is tried again with its stream; nothing it would have held is lost. */
  @Test
  fun aFailedReadOpensTheLogAgain() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    f.reads.last().completeExceptionally(IOException("reset"))
    runCurrent()
    assertTrue(f.tail.states.value["talos"] is TailState.Reconnecting)
    advanceTimeBy(backoffMs(1) + 1)
    f.read((1..3).map { plain("$it") })
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals(listOf("1", "2", "3"), f.screen.map { it.text })
  }

  @Test
  fun aSeamDropsTheOverlapAtItsLongestPlace() {
    // The read ends "a b a"; the stream repeats "a b a" and goes on: all three are the overlap.
    val seam = Seam(listOf("x", "a", "b", "a").map(::plain), drifting = false)
    val out = listOf("a", "b", "a", "c").flatMap { seam.take(plain(it)) }
    assertEquals(listOf("c"), out.map { it.text })
    // A stream with nothing in common with the read: every line is new at once.
    val none = Seam(listOf("x", "y").map(::plain), drifting = false)
    assertEquals(listOf("n"), none.take(plain("n")).map { it.text })
  }


  /** A stream whose connection comes up well after the read ended: its overlap is still the read's, and shows once. */
  @Test
  fun aStreamLateAfterTheReadStillMeetsIt() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    f.read((1..12).map { plain("$it") })
    runCurrent()
    advanceTimeBy(LiveTail.SETTLE_MS * 3)
    (3..12).forEach { f.opens[0].send(plain("$it")) }
    f.opens[0].send(plain("13"))
    advanceTimeBy(LiveTail.BATCH_MS + 10)
    assertEquals((1..13).map { "$it" }, f.screen.map { it.text })
  }

  /** A stream that breaks again at each opening, though its read works, ends failed after its attempts. */
  @Test
  fun aStreamThatKeepsBreakingFailsThoughItsReadWorks() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    repeat(LiveTail.ATTEMPTS + 1) { i ->
      f.opens.last().close(IOException("GOAWAY"))
      f.read(listOf(plain("a")))
      runCurrent()
      if (i < LiveTail.ATTEMPTS) advanceTimeBy(backoffMs(i + 1) + 1)
    }
    assertTrue(f.tail.states.value["talos"] is TailState.Failed)
    assertEquals(listOf("a"), f.screen.map { it.text })
  }

  /** An empty log reads nothing: no batch, and the log says it is live with no line. */
  @Test
  fun anEmptyReadDrawsNothing() = runTest {
    val f = Service(this, t0)
    f.tail.start(listOf("talos"))
    runCurrent()
    f.read(emptyList())
    advanceTimeBy(LiveTail.SETTLE_MS + 10)
    assertTrue(f.batches.isEmpty())
    assertNull(f.tail.lastLineAt.value)
    assertTrue(f.tail.settled.value)
  }

}
