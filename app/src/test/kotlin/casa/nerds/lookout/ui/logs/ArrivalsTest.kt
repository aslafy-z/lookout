package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArrivalsTest {

  private val t0 = Instant.parse("2026-12-09T06:00:00Z")

  private fun lines(n: Int, from: Int = 0) = (from until from + n).map { LogLine(null, "line $it", t0.plusMillis(it.toLong()), source = "web") }

  @Test
  fun aBatchThatComesWhileFollowedIsTintedWhole() {
    val batch = lines(3)
    val arrival = Arrivals().take(batch, 0, following = true)
    assertNotNull(arrival)
    assertTrue(batch.all { it in arrival!! })
  }

  @Test
  fun aPausedLogTintsNothing() {
    assertNull(Arrivals().take(lines(3), 0, following = false))
  }

  @Test
  fun aBurstTintsItsNewestLinesOnly() {
    val batch = lines(100)
    val arrival = Arrivals().take(batch, 0, following = true)!!
    assertEquals(Arrivals.MAX_TINTED, batch.count { it in arrival })
    assertTrue(batch.last() in arrival)
    assertFalse(batch.first() in arrival)
  }

  @Test
  fun aFloodIsNotTinted() {
    val arrivals = Arrivals()
    var at = 0L
    var tinted = 0
    // 300 lines a second, in batches of 45 every 150 ms.
    repeat(20) { i ->
      if (arrivals.take(lines(45, i * 45), at, following = true) != null) tinted++
      at += 150
    }
    assertTrue("only the first batches of a flood are tinted, got $tinted", tinted <= 5)
    // The pace falls again: the next batch is tinted.
    assertNotNull(arrivals.take(lines(2, 9_000), at + 2_000, following = true))
  }

  @Test
  fun aBatchWithoutTintLeavesNoArrivalToTintAgain() {
    val arrivals = Arrivals()
    assertNotNull(arrivals.take(lines(3), 0, following = true))
    // A batch while paused: the last arrival is not current any more.
    arrivals.take(lines(1, 5), 150, following = false)
    assertNull(arrivals.current.value)
    assertNotNull(arrivals.take(lines(1, 10), 300, following = true))
    arrivals.clear()
    assertNull(arrivals.current.value)
  }

  @Test
  fun eachLineHasItsOwnIdThatACopyKeeps() {
    val a = LogLine(null, "same", t0)
    val b = LogLine(null, "same", t0)
    assertEquals(a, b)
    assertTrue(a.seq != b.seq)
    assertEquals(a.seq, StructuredLog.apply(a.copy(text = """{"msg":"x"}""")).seq)
  }

  @Test
  fun aLineWithoutTimeIsTheOneThatArrivedNotItsTwin() {
    // A periodic Talos message without a time of its own: the old copy is not tinted with the new.
    val old = LogLine("06:00:00", "probe ok")
    val new = LogLine("06:00:00", "probe ok")
    val arrival = Arrivals().take(listOf(new), 0, following = true)!!
    assertTrue(new in arrival)
    assertFalse(old in arrival)
    // Read apart (a klog or JSON line of a Talos service), it is still the line that came.
    val json = LogLine(null, """{"level":"info","msg":"served"}""")
    assertTrue(StructuredLog.apply(json) in Arrivals().take(listOf(json), 0, following = true)!!)
  }

  @Test
  fun markersAreEventsNotArrivals() {
    val marker = LogMarker.line("web-2", LogMarker.Joined, t0)
    assertNull(Arrivals().take(listOf(marker), 0, following = true))
  }

  @Test
  fun aBatchOfMarkersLeavesTheLastArrivalTinted() {
    val arrivals = Arrivals()
    val arrival = arrivals.take(lines(2), 0, following = true)
    // A pod joined a moment later: its marker comes alone, before the rows read the arrival.
    arrivals.take(listOf(LogMarker.line("web-2", LogMarker.Joined, t0)), 50, following = true)
    assertEquals(arrival, arrivals.current.value)
  }

  @Test
  fun aSlowOpeningReplayIsNotAnArrival() {
    val replay = OpeningReplay()
    // 500 lines over a slow link: a batch every 150 ms for 3 s, the stream settled after the first second.
    val during = (0..20).map { replay.over(it * 150L, settled = it * 150L > 1_000) }
    assertTrue(during.none { it })
    // A line a while after the replay stopped arrived.
    assertTrue(replay.over(3_000 + 1_500, settled = true))
  }

  @Test
  fun aBusySourceArrivesOnceItsReplayHadTime() {
    val replay = OpeningReplay()
    val over = (0..100).map { replay.over(it * 150L, settled = it > 7) }
    assertFalse(over.first())
    assertTrue(over.last())
  }

  @Test
  fun theFirstBatchOfAStreamNeverArrives() {
    val replay = OpeningReplay()
    // An empty log: the stream settled quiet, then a line came. Its first batch could be a replay late on a slow link.
    assertFalse(replay.over(5_000, settled = true))
    assertTrue(replay.over(6_500, settled = true))
    // The stream opened again: it replays first.
    replay.reopened()
    assertFalse(replay.over(9_000, settled = true))
    assertTrue(replay.over(10_500, settled = true))
  }

  /** A Talos stream whose first message takes longer than it takes to settle: its replay is not tinted. */
  @Test
  fun aReplayAfterASlowConnectIsNotAnArrival() = runTest {
    val opens = ArrayList<Channel<LogLine>>()
    val replay = OpeningReplay()
    val tinted = ArrayList<Boolean>()
    lateinit var tail: LiveTail
    tail =
      LiveTail(
        backgroundScope,
        open = { _, _, _ -> Channel<LogLine>(Channel.UNLIMITED).also { opens += it }.consumeAsFlow() },
        ended = { _, broke -> if (broke == null) TailEnd.Closed else null },
        describe = { ReadFailure(FailureKind.NO_ANSWER, raw("no answer"), raw("no answer")) },
        shown = { emptyList() },
        deliver = { tinted += replay.over(testScheduler.currentTime, tail.settled.value) },
        clock = { t0.plusMillis(testScheduler.currentTime) },
        silenceAnswers = true,
        timed = false,
      )
    tail.start(listOf("talos"))
    runCurrent()
    // TLS and the first message take 2.5 s on a slow mobile link, then the replay trickles in for 3 s.
    advanceTimeBy(2_500)
    repeat(30) {
      opens[0].send(LogLine(null, "replay$it"))
      advanceTimeBy(100)
    }
    // Held until it stops, then drawn in one batch.
    advanceTimeBy(LiveTail.OPENING_GAP_MS + LiveTail.BATCH_MS + 50)
    assertEquals(1, tinted.size)
    assertFalse("replay batches taken as arrivals: $tinted", tinted.any { it })
  }

  @Test
  fun aLineReadApartIsStillTheLineThatArrived() {
    val raw = LogLine("06:00:00", """{"level":"info","msg":"served"}""", t0, source = "web")
    val arrival = Arrivals().take(listOf(raw), 0, following = true)!!
    assertTrue(StructuredLog.apply(raw) in arrival)
  }
}
