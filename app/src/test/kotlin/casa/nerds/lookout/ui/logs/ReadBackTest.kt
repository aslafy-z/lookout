package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.talos.Grpc
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.testing.FakeServer
import dev.talos.api.common.Common
import dev.talos.api.machine.Machine
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A log read back past the lines it opened on, to the start of what the source gives, within what a log holds. */
class ReadBackTest {
  private val t0 = Instant.parse("2026-12-10T08:00:00Z")

  /** A pod's log of [count] lines, one a second, as the kubelet writes them with their time. */
  private fun podLog(count: Int, from: Int = 0): MutableList<String> = (from until from + count).mapTo(ArrayList()) { "${t0.plusSeconds(it.toLong())} line $it" }

  /** A kubelet behind [server] that answers the newest `tailLines` of [log], as it stands at each read. */
  private fun kubelet(server: FakeServer, log: () -> List<String>) {
    server.dispatcher = { request ->
      val tail = request.url.queryParameter("tailLines")?.toInt() ?: Int.MAX_VALUE
      MockResponse.Builder().body(log().takeLast(tail).joinToString("\n", postfix = "\n")).build()
    }
  }

  private fun pod(server: FakeServer, container: String = "app", source: String? = null): OlderSource {
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    return OlderSource("$source/$container", mine = { it.marker == null && it.source == source && it.container == container }) { count ->
      SourceRead(kube.logs("media", source ?: "web-1", container, previous = false, tailLines = count).lineSequence().filter { it.isNotEmpty() }.map { LogLine.parse(it, source, container = container) }.toList())
    }
  }

  private fun parsed(raw: List<String>, source: String? = null, container: String = "app") = raw.map { LogLine.parse(it, source, container = container) }

  private fun numbers(lines: List<LogLine>) = lines.map { it.text.substringAfter("line ").toInt() }

  @Test
  fun aJumpReadsAPodLogBackToItsStartInOneRead() = runBlocking {
    val log = podLog(1_200)
    val server = FakeServer()
    kubelet(server) { log }
    // The log opened on its last 500 lines.
    val shown = parsed(log.takeLast(LogOpening.TAIL))
    val read = readBack(shown, emptyList(), listOf(pod(server)), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 1_200).toList(), numbers(read.lines))
    assertEquals(Older.START, read.older)
    // The lines shown are kept as they were, rows and all.
    assertTrue(read.lines.takeLast(LogOpening.TAIL).zip(shown).all { (a, b) -> a === b })
    // One read: the lines known, the ones wanted, and some slack.
    assertEquals(1, server.requestCount)
    assertEquals("${LogOpening.TAIL + ReadBack.MAX_LINES - LogOpening.TAIL + ReadBack.SLACK}", server.takeRequest().url.queryParameter("tailLines"))
  }

  @Test
  fun aJumpStopsAtWhatALogHoldsAndSaysSo() = runBlocking {
    val log = podLog(20_000)
    val server = FakeServer()
    kubelet(server) { log }
    val shown = parsed(log.takeLast(LogOpening.TAIL))
    val read = readBack(shown, emptyList(), listOf(pod(server)), emptySet(), want = ReadBack.MAX_LINES)
    // The newest 5,000 lines, without a gap: the oldest ones are not read.
    assertEquals((15_000 until 20_000).toList(), numbers(read.lines))
    assertEquals(Older.CAP, read.older)
    // At the cap, nothing more is read.
    val again = readBack(read.lines, emptyList(), listOf(pod(server)), read.started, want = ReadBack.PAGE)
    assertEquals(1, server.requestCount)
    assertEquals(Older.CAP, again.older)
  }

  @Test
  fun aScrollReadsAPageAndMore() = runBlocking {
    val log = podLog(3_000)
    val server = FakeServer()
    kubelet(server) { log }
    val page = readBack(parsed(log.takeLast(LogOpening.TAIL)), emptyList(), listOf(pod(server)), emptySet(), want = ReadBack.PAGE)
    assertEquals((1_500 until 3_000).toList(), numbers(page.lines))
    assertEquals(Older.MORE, page.older)
    val next = readBack(page.lines, emptyList(), listOf(pod(server)), page.started, want = ReadBack.PAGE)
    assertEquals((500 until 3_000).toList(), numbers(next.lines))
    val last = readBack(next.lines, emptyList(), listOf(pod(server)), next.started, want = ReadBack.PAGE)
    assertEquals((0 until 3_000).toList(), numbers(last.lines))
    assertEquals(Older.START, last.older)
  }

  @Test
  fun linesWrittenDuringTheReadAndLinesWaitingAreNotReadTwice() = runBlocking {
    val log = podLog(2_000)
    val server = FakeServer()
    // Paused: 30 lines came and wait; 40 more were written since, not delivered yet.
    val shown = parsed(log.takeLast(LogOpening.TAIL))
    val held = parsed(podLog(30, from = 2_000))
    log += podLog(70, from = 2_000)
    kubelet(server) { log }
    val read = readBack(shown, held, listOf(pod(server)), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 2_000).toList(), numbers(read.lines))
    assertEquals(Older.START, read.older)
  }

  @Test
  fun severalStreamsShareWhatALogHoldsAndGoInByTime() = runBlocking {
    // A quiet pod of 100 lines and a busy one of 9,000, each opened on its last 500 at most.
    val quiet = (0 until 100).map { "${t0.plusSeconds(it * 60L)} line $it" }
    val busy = (0 until 9_000).map { "${t0.plusSeconds(it.toLong())} line $it" }
    val quietServer = FakeServer()
    val busyServer = FakeServer()
    kubelet(quietServer) { quiet }
    kubelet(busyServer) { busy }
    val shown = LogLine.merge(listOf(parsed(quiet, "web-a"), parsed(busy.takeLast(LogOpening.TAIL), "web-b")))
    val sources = listOf(pod(quietServer, source = "web-a"), pod(busyServer, source = "web-b"))
    // The quiet pod was read whole at the opening.
    val read = readBack(shown, emptyList(), sources, setOf("web-a/app"), want = ReadBack.MAX_LINES)
    assertEquals(0, quietServer.requestCount)
    assertEquals(ReadBack.MAX_LINES, read.lines.size)
    assertEquals(Older.CAP, read.older)
    // The busy pod's lines fill what is left, the newest of them, by time among the quiet pod's.
    assertEquals((9_000 - (ReadBack.MAX_LINES - 100) until 9_000).toList(), numbers(read.lines.filter { it.source == "web-b" }))
    assertEquals(read.lines.mapNotNull { it.instant }.sorted(), read.lines.mapNotNull { it.instant })
  }

  @Test
  fun aStreamThatEndsEarlyLeavesItsShareToTheOthers() = runBlocking {
    val short = (0 until 600).map { "${t0.plusSeconds(it.toLong())} line $it" }
    val long = (0 until 4_000).map { "${t0.plusSeconds(it.toLong())} line $it" }
    val a = FakeServer()
    val b = FakeServer()
    kubelet(a) { short }
    kubelet(b) { long }
    val shown = LogLine.merge(listOf(parsed(short.takeLast(LogOpening.TAIL), "web-a"), parsed(long.takeLast(LogOpening.TAIL), "web-b")))
    val read = readBack(shown, emptyList(), listOf(pod(a, source = "web-a"), pod(b, source = "web-b")), emptySet(), want = ReadBack.MAX_LINES)
    // Each was asked for half of the 4,000 left; the short one gave 100, and a second round gave its share to the long one.
    assertEquals((0 until 600).toList(), numbers(read.lines.filter { it.source == "web-a" }))
    assertEquals((0 until 4_000).toList(), numbers(read.lines.filter { it.source == "web-b" }))
    assertEquals(Older.START, read.older)
    assertEquals(setOf("web-a/app", "web-b/app"), read.started)
  }

  @Test
  fun aSourceThatNoLongerHoldsTheOldestLineShownHasNothingOlder() = runBlocking {
    // The kubelet rotated its file: it starts after the oldest line shown.
    val log = podLog(3_000)
    val server = FakeServer()
    kubelet(server) { log.drop(2_800) }
    val shown = parsed(log.takeLast(LogOpening.TAIL))
    val read = readBack(shown, emptyList(), listOf(pod(server)), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((2_500 until 3_000).toList(), numbers(read.lines))
    assertEquals(Older.START, read.older)
  }

  @Test
  fun aTalosServiceIsAskedForItsNewestLinesAndTheKernelForItsWholeBuffer() = runBlocking {
    val service = (0 until 800).map { "2026/12/10 08:00:00.${"%06d".format(it)} line $it" }
    val server = FakeServer("https://talos.test")
    server.dispatcher = { request ->
      val asked = Machine.LogsRequest.parseFrom(Grpc.unframe(request.body!!.toByteArray()).single()).tailLines
      grpc(service.takeLast(asked).joinToString("\n", postfix = "\n"))
    }
    val talos = TalosClient(Grpc("https://talos.test", server.client))
    val source = OlderSource("talos", mine = { it.marker == null }) { count -> talos.serviceTail("10.5.0.2", "kubelet", count).let { SourceRead(it.lines.map(LogLine::parseService), it.sent) } }
    val shown = service.takeLast(LogOpening.TAIL).map(LogLine::parseService)
    val read = readBack(shown, emptyList(), listOf(source), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 800).toList(), numbers(read.lines))
    assertEquals(Older.START, read.older)

    // The kernel's buffer, read again: its times moved by up to a second, and it is read once whatever is asked.
    val kernel = (0 until 3_000).map { "kern:    info: [${t0.plusSeconds(it.toLong())}]: line $it" }
    val moved = (0 until 3_000).map { "kern:    info: [${t0.plusSeconds(it.toLong()).plusMillis(400)}]: line $it" }
    var reads = 0
    val dmesg = OlderSource("talos", mine = { it.marker == null }, drifting = true, whole = true) { reads++; SourceRead(moved.map { LogLine.parseDmesg(it) }) }
    val kept = kernel.takeLast(LogOpening.MAX_LINES).map { LogLine.parseDmesg(it) }
    val whole = readBack(kept, emptyList(), listOf(dmesg), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 3_000).toList(), numbers(whole.lines))
    assertEquals(Older.START, whole.older)
    assertEquals(1, reads)
  }

  @Test
  fun blankLinesAServiceWritesDoNotEndItsReadEarly() = runBlocking {
    // One line in five is blank: the machine counts it in what it sends, the read drops it.
    val service = (0 until 4_000).map { if (it % 5 == 4) "" else "2026/12/10 08:00:00.${"%06d".format(it)} line $it" }
    val server = FakeServer("https://talos.test")
    server.dispatcher = { request ->
      val asked = Machine.LogsRequest.parseFrom(Grpc.unframe(request.body!!.toByteArray()).single()).tailLines
      grpc(service.takeLast(asked).joinToString("\n", postfix = "\n"))
    }
    val talos = TalosClient(Grpc("https://talos.test", server.client))
    val opening = talos.serviceTail("10.5.0.2", "kubelet", LogOpening.TAIL)
    // The opening read was full: the log does not start there.
    assertEquals(LogOpening.TAIL, opening.sent)
    assertEquals(LogOpening.TAIL * 4 / 5, opening.lines.size)
    val source = OlderSource("talos", mine = { it.marker == null }) { count -> talos.serviceTail("10.5.0.2", "kubelet", count).let { SourceRead(it.lines.map(LogLine::parseService), it.sent) } }
    val page = readBack(opening.lines.map(LogLine::parseService), emptyList(), listOf(source), emptySet(), want = ReadBack.PAGE)
    assertEquals(Older.MORE, page.older)
    assertEquals(400 + ReadBack.PAGE, page.lines.size)
  }

  @Test
  fun theCapIsFilledToTheLastLineWhateverTheNumberOfStreams() = runBlocking {
    // Three streams and an odd room: each its part, the first ones a line more.
    val servers = (0 until 3).map { FakeServer().also { s -> kubelet(s) { podLog(9_000) } } }
    val shown = LogLine.merge((0 until 3).map { parsed(podLog(9_000).takeLast(333), "web-$it") })
    val read = readBack(shown, emptyList(), servers.mapIndexed { i, s -> pod(s, source = "web-$i") }, emptySet(), want = ReadBack.MAX_LINES)
    assertEquals(ReadBack.MAX_LINES, read.lines.size)
    assertEquals(Older.CAP, read.older)
  }

  @Test
  fun aSourceThatFailsIsLeftWhileTheOthersAreRead() = runBlocking {
    val log = podLog(3_000)
    val server = FakeServer()
    kubelet(server) { log }
    val gone = FakeServer()
    gone.dispatcher = { MockResponse.Builder().code(404).body("{\"kind\":\"Status\",\"code\":404}").build() }
    val shown = LogLine.merge(listOf(parsed(log.takeLast(LogOpening.TAIL), "web-a"), parsed(podLog(10, from = 2_990), "web-b")))
    val read = readBack(shown, emptyList(), listOf(pod(server, source = "web-a"), pod(gone, source = "web-b")), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 3_000).toList(), numbers(read.lines.filter { it.source == "web-a" }))
    // What failed may hold older lines: not said to start.
    assertEquals(Older.MORE, read.older)
    // Read again with nothing more to give but what fails: the failure is the answer.
    val failed = runCatching { readBack(read.lines, emptyList(), listOf(pod(server, source = "web-a"), pod(gone, source = "web-b")), read.started, want = ReadBack.PAGE) }
    assertTrue(failed.isFailure)
  }

  @Test
  fun linesThatWaitedAndWereDroppedAreAskedForToo() = runBlocking {
    // Paused a long time: 2,500 lines came, the newest 2,000 wait, 500 were dropped.
    val log = podLog(1_000)
    val shown = parsed(log.takeLast(LogOpening.TAIL))
    log += podLog(2_500, from = 1_000)
    val held = parsed(log.takeLast(LogOpening.MAX_LINES))
    val server = FakeServer()
    kubelet(server) { log }
    val state = (0 until 5).fold(LogsUiState(lines = shown, follow = false)) { acc, i -> acc.received(parsed(log.subList(1_000 + i * 500, 1_500 + i * 500)), LogOpening.MAX_LINES) }
    assertEquals(500, state.dropped)
    assertEquals(held, state.held)
    val read = readBack(shown, state.held, listOf(pod(server)), emptySet(), want = ReadBack.MAX_LINES, gap = state.dropped)
    assertEquals((0 until 1_000).toList(), numbers(read.lines))
    assertEquals(Older.START, read.older)
  }

  @Test
  fun aReadBackThatGetsNothingEndsRatherThanRunAgain() = runBlocking {
    // Each read is full and holds only lines known: the source writes faster than it is read.
    val shown = parsed(podLog(500))
    var reads = 0
    val flood = OlderSource("/app", mine = { true }) { count -> reads++; SourceRead(shown + parsed(podLog(count - 500, from = 500))) }
    val read = readBack(shown, emptyList(), listOf(flood), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals(Older.START, read.older)
    assertEquals(1, reads)
  }

  /** The lines [above] and [below] a hole of the container `app` of `web-1`, as a return after a long absence leaves them. */
  private fun holed(above: List<LogLine>, below: List<LogLine>) = above + LogMarker.line("web-1", LogMarker.Skipped, below.first().instant!!.minusNanos(1), "app") + below

  /** A source that holds [log], as [parsed], and answers its newest lines. */
  private fun holding(log: () -> List<LogLine>, source: String? = null, asked: MutableList<Int> = ArrayList()) =
    OlderSource("${source ?: "web-1"}/app", mine = { it.marker == null && it.source == source }, marks = { it.source == (source ?: "web-1") }) { count ->
      asked += count
      SourceRead(log().takeLast(count))
    }

  @Test
  fun linesSkippedWhileAwayAreReadBackInTheirPlaceFirst() = runBlocking {
    val log = parsed(podLog(4_500))
    val shown = holed(log.subList(500, 1_000), log.takeLast(500))
    val first = readBack(shown, emptyList(), listOf(holding({ log })), emptySet(), want = ReadBack.PAGE)
    // The newest of them, right after the marker, which stays before them.
    assertEquals((500 until 1_000) + (3_000 until 4_500), numbers(first.lines.filter { it.marker == null }))
    assertEquals(LogMarker.Skipped, first.lines[500].marker)
    assertEquals(Older.MORE, first.older)
    // Then the rest, and the ones before the oldest line shown: the marker goes.
    val whole = readBack(first.lines, emptyList(), listOf(holding({ log })), first.started, want = ReadBack.MAX_LINES)
    assertEquals((0 until 4_500).toList(), numbers(whole.lines))
    assertEquals(Older.START, whole.older)
  }

  @Test
  fun aHoleTheNodeNoLongerHoldsKeepsItsMarkerAndTheLinesAbove() = runBlocking {
    val log = parsed(podLog(4_000))
    val shown = holed(log.take(500), log.takeLast(500))
    val read = readBack(shown, emptyList(), listOf(holding({ log.drop(3_400) })), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 500) + (3_400 until 4_000), numbers(read.lines.filter { it.marker == null }))
    assertEquals(LogMarker.Skipped, read.lines[500].marker)
    assertEquals(Older.START, read.older)
  }

  @Test
  fun aHoleAmongSeveralStreamsIsFilledByTime() = runBlocking {
    val a = parsed(podLog(1_000), "web-1")
    val b = parsed(podLog(1_000), "web-2")
    val shown = LogLine.merge(listOf(holed(a.take(100), a.takeLast(100)), b.takeLast(200)))
    val read = readBack(shown, emptyList(), listOf(holding({ a }, "web-1"), holding({ b }, "web-2")), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 1_000).flatMap { listOf(it, it) }, numbers(read.lines))
    assertEquals(Older.START, read.older)
  }

  @Test
  fun aTapOnTheMarkerReadsTheHoleAndNothingOlder() = runBlocking {
    val log = parsed(podLog(4_500))
    val shown = holed(log.subList(1_000, 1_500), log.takeLast(500))
    val asked = ArrayList<Int>()
    val read = readBack(shown, emptyList(), listOf(holding({ log }, asked = asked)), emptySet(), want = ReadBack.MAX_LINES, holes = true)
    assertEquals((1_000 until 4_500).toList(), numbers(read.lines))
    assertEquals(Older.MORE, read.older)
    assertEquals(emptySet<String>(), read.started)
    assertEquals(1, asked.size)
  }

  @Test
  fun aHoleReadAloneAmongOtherStreamsIsFilledByTime() = runBlocking {
    val a = parsed(podLog(1_000), "web-1")
    val b = parsed(podLog(1_000), "web-2")
    val shown = LogLine.merge(listOf(holed(a.take(100), a.takeLast(100)), b))
    val read = readBack(shown, emptyList(), listOf(holding({ a }, "web-1")), emptySet(), want = ReadBack.MAX_LINES, holes = true, interleaved = true)
    assertEquals((0 until 1_000).flatMap { listOf(it, it) }, numbers(read.lines))
  }

  @Test
  fun aHoleTheNodeCannotFillIsToldGoneAndAnotherStreamKeepsItsOlderLines() = runBlocking {
    val log = parsed(podLog(4_000), "web-1")
    val shown = holed(log.take(500), log.takeLast(500))
    val state = LogsUiState(lines = shown, follow = true)
    assertEquals(listOf<HoleLook>(HoleLook.Open), state.holes().values.toList())
    val asked = state.fillingHole(shown[500].seq)
    assertFalse(asked.follow)
    assertEquals(HoleLook.Reading, asked.holes()[shown[500].seq])
    val read = readBack(shown, emptyList(), listOf(holding({ log.drop(3_400) }, "web-1")), emptySet(), want = ReadBack.MAX_LINES, holes = true)
    val filled = asked.filled(read, listOf("web-1/app", "web-2/app"))
    assertEquals((0 until 500) + (3_400 until 4_000), numbers(filled.lines.filter { it.marker == null }))
    assertEquals(listOf<HoleLook>(HoleLook.Gone), filled.holes().values.toList())
    assertEquals(Older.MORE, filled.older)
    assertEquals(Older.START, asked.filled(read, listOf("web-1/app")).older)
  }

  @Test
  fun onlyTheLastHoleOfAStreamStillRunningCanBeRead() {
    val at = t0.plusSeconds(100)
    val first = LogMarker.line("web-1", LogMarker.Skipped, at, "app")
    val last = LogMarker.line("web-1", LogMarker.Skipped, at.plusSeconds(1), "app")
    val other = LogMarker.line("web-2", LogMarker.Skipped, at, "app")
    assertEquals(setOf(last.seq, other.seq), LogsUiState(lines = listOf(first, other, last)).holes().keys)
    // The kubelet gives the lines of the run after the restart, and none of a pod that is gone.
    val restarted = LogMarker.line("web-1", LogMarker.Restarted(1), at.plusSeconds(2))
    val deleted = LogMarker.line("web-2", LogMarker.Left(TailEnd.Deleted), at.plusSeconds(2))
    assertEquals(emptySet<Long>(), LogsUiState(lines = listOf(first, other, last, restarted, deleted)).holes().keys)
    assertEquals(HoleLook.Full, LogsUiState(lines = listOf(last), older = Older.CAP).holes()[last.seq])
  }

  @Test
  fun aLogOfAnotherRunAboveTheMarkerOfARestartIsNotLookedFor() = runBlocking {
    val old = parsed(podLog(300))
    val run = parsed(podLog(3_000, from = 1_000))
    val shown = old + LogMarker.line("web-1", LogMarker.Restarted(1), run.first().instant!!) + run.takeLast(1_000)
    val read = readBack(shown, emptyList(), listOf(holding({ run })), emptySet(), want = ReadBack.MAX_LINES)
    assertEquals((0 until 300) + (1_000 until 4_000), numbers(read.lines.filter { it.marker == null }))
    assertEquals(Older.START, read.older)
  }

  @Test
  fun linesKnownPastTheReachOfAReadClaimNoStart() = runBlocking {
    val log = parsed(podLog(60_000))
    val asked = ArrayList<Int>()
    // Paused, 100 lines wait past a hole no marker on screen tells.
    val read = readBack(log.take(500), log.takeLast(100), listOf(holding({ log }, asked = asked)), emptySet(), want = ReadBack.PAGE)
    assertEquals(Older.CAP, read.older)
    assertEquals(log.take(500), read.lines)
    assertTrue("$asked", asked.last() >= ReadBack.REACH && asked.size <= 5)
    // Within reach, a second read finds them.
    val near = readBack(log.subList(55_000, 55_500), log.takeLast(100), listOf(holding({ log })), emptySet(), want = ReadBack.PAGE)
    assertEquals((54_000 until 55_500).toList(), numbers(near.lines))
    assertEquals(Older.MORE, near.older)
  }

  @Test
  fun aHoleOrAStreamReadInPartForgetsTheStart() {
    val state = LogsUiState(lines = parsed(podLog(10)), follow = true, older = Older.START, started = setOf("web-1/app", "web-2/app"))
    val hole = LogMarker.line("web-1", LogMarker.Skipped, t0.plusSeconds(20), "app")
    assertEquals(Older.MORE, state.received(listOf(hole), LogOpening.MAX_LINES).older)
    assertEquals(Older.START, state.paused().received(listOf(hole), LogOpening.MAX_LINES).older)
    assertEquals(Older.MORE, state.paused().received(listOf(hole), LogOpening.MAX_LINES).followed(LogOpening.MAX_LINES).older)
    assertEquals(setOf("web-1/app") to Older.MORE, state.unstarted(listOf("web-2/app")).let { it.started to it.older })
  }

  @Test
  fun moreLinesDroppedWhileWaitingThanALogHoldsAreNotReadFor() = runBlocking {
    var reads = 0
    val source = OlderSource("/app", mine = { true }) { reads++; SourceRead(emptyList()) }
    val read = readBack(parsed(podLog(500)), emptyList(), listOf(source), emptySet(), want = ReadBack.MAX_LINES, gap = ReadBack.MAX_LINES + 1)
    assertEquals(Older.CAP, read.older)
    assertEquals(0, reads)
  }

  @Test
  fun olderLinesAreTheOnesBeforeTheFirstLinesKnownWhereTheRestCanFollow() {
    fun l(text: String) = LogLine("08:00:00", text, t0)
    // "a b" shows twice in the read: the lines known are the last ones, so the second place is theirs.
    val read = listOf("x", "a", "b", "y", "a", "b", "c").map(::l)
    assertEquals(listOf("x", "a", "b", "y"), olderThan(read, listOf("a", "b", "c").map(::l), drifting = false)!!.map { it.text })
    // Nothing known: the whole read is older.
    assertEquals(read, olderThan(read, emptyList(), drifting = false))
    assertNull(olderThan(read, listOf(l("z")), drifting = false))
  }

  @Test
  fun followingAgainKeepsTheNewestLinesAndForgetsTheStartOfTheStreams() {
    val lines = (0 until ReadBack.MAX_LINES).map { LogLine("08:00:00", "line $it", t0.plusSeconds(it.toLong())) }
    val read = LogsUiState(lines = lines, follow = false, older = Older.START, started = setOf("web-1/app"), held = listOf(LogLine("09:00:00", "new", t0.plusSeconds(10_000))))
    val followed = read.followed(LogOpening.MAX_LINES)
    assertEquals(LogOpening.MAX_LINES, followed.lines.size)
    assertEquals("new", followed.lines.last().text)
    assertEquals(Older.MORE, followed.older)
    assertTrue(followed.started.isEmpty())
    // Nothing cut: the start is still shown.
    val short = LogsUiState(lines = lines.take(10), follow = false, older = Older.START, started = setOf("web-1/app")).followed(LogOpening.MAX_LINES)
    assertEquals(Older.START, short.older)
    // A read back on its way is left.
    assertEquals(Older.MORE, LogsUiState(lines = lines.take(10), follow = false, older = Older.LOADING).followed(LogOpening.MAX_LINES).older)
  }

  @Test
  fun newLinesThatPushTheOldestOutForgetTheStart() {
    val lines = (0 until LogOpening.MAX_LINES).map { LogLine("08:00:00", "line $it", t0.plusSeconds(it.toLong())) }
    val state = LogsUiState(lines = lines, follow = true, older = Older.START, started = setOf("web-1/app"))
    val after = state.received(listOf(LogLine("09:00:00", "new", t0.plusSeconds(10_000))), LogOpening.MAX_LINES)
    assertEquals(Older.MORE, after.older)
    assertFalse("web-1/app" in after.started)
    // Paused, the lines wait: the top stays.
    assertEquals(Older.START, state.copy(follow = false).received(listOf(LogLine("09:00:00", "new", t0)), LogOpening.MAX_LINES).older)
    // A history keeps its own: its lines never stream.
    assertEquals(Older.CAP, LogsUiState(history = true, older = Older.CAP).followed(LogOpening.MAX_LINES).older)
  }

  private fun grpc(text: String): MockResponse =
    MockResponse.Builder()
      .addHeader("Content-Type", "application/grpc")
      .addHeader("grpc-status", "0")
      .body(Buffer().write(Grpc.frame(Common.Data.newBuilder().setBytes(com.google.protobuf.ByteString.copyFromUtf8(text)).build().toByteArray())))
      .build()
}
