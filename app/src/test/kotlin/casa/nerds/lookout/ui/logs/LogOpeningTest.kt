package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.talos.Grpc
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.testing.FakeServer
import dev.talos.api.common.Common
import dev.talos.api.machine.Machine
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each source of a log asks for to open on: its newest lines, bounded, before its live ones. */
class LogOpeningTest {

  @Test
  fun aLogOpensOnTheNewestLinesOfEachSourceWithinWhatItKeeps() {
    assertEquals(LogOpening.TAIL, LogOpening.tailOf(1))
    assertEquals(LogOpening.TAIL, LogOpening.tailOf(4))
    // Ten pods: as many lines of each as the log keeps of them all, so no source's lines are all cut.
    assertEquals(LogOpening.MAX_LINES / 10, LogOpening.tailOf(10))
    assertTrue((1..40).all { it * LogOpening.tailOf(it) <= LogOpening.MAX_LINES })
  }

  @Test
  fun aPodLogReadIsBoundedAndItsStreamFollowsFromATime() = runBlocking {
    val server = FakeServer()
    server.dispatcher = { MockResponse.Builder().body("2026-12-10T10:00:01Z a\n").build() }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    kube.logs("media", "web-1", "app", previous = false, tailLines = LogOpening.tailOf(1))
    val read = server.takeRequest().target
    assertTrue(read, "tailLines=${LogOpening.TAIL}" in read)
    assertFalse(read, "follow" in read || "sinceTime" in read)
    kube.followLogs("media", "web-1", "app", tailLines = 0, since = java.time.Instant.parse("2026-12-10T10:00:01Z")).toList()
    val follow = server.takeRequest().target
    assertTrue(follow, "sinceTime=2026-12-10T10%3A00%3A01Z" in follow && "follow=true" in follow)
    assertFalse(follow, "tailLines" in follow)
    // Opened again, it asks for as many of the lines it missed as a first read would.
    kube.followLogs("media", "web-1", "app", tailLines = 500, since = java.time.Instant.parse("2026-12-10T10:00:01Z")).toList()
    val back = server.takeRequest().target
    assertTrue(back, "sinceTime=2026-12-10T10%3A00%3A01Z" in back && "tailLines=500" in back)
  }

  @Test
  fun aTalosLogReadsItsRecentLinesWholeBesideAStreamOfNewOnes() = runBlocking {
    val server = FakeServer("https://talos.test")
    // The machine sends each kernel message apart, a line cut across two messages is joined, a blank one dropped.
    server.dispatcher = { MockResponse.Builder().addHeader("Content-Type", "application/grpc").addHeader("grpc-status", "0").body(Buffer().write(Grpc.frame(data("a\nb"))).write(Grpc.frame(data("c\n\n"))).write(Grpc.frame(data("d\n")))).build() }
    val talos = TalosClient(Grpc("https://talos.test", server.client))
    assertEquals(listOf("a", "bc", "d"), talos.serviceLogs("10.5.0.2", "kubelet", LogOpening.TAIL))
    val read = logs(server)
    assertEquals(LogOpening.TAIL, read.tailLines)
    assertFalse(read.follow)
    talos.followServiceLogs("10.5.0.2", "kubelet", tail = LogOpening.OVERLAP).toList()
    val stream = logs(server)
    assertEquals(LogOpening.OVERLAP, stream.tailLines)
    assertTrue(stream.follow)
    assertEquals(listOf("a", "bc", "d"), talos.dmesg("10.5.0.2"))
    val whole = dmesg(server)
    assertFalse(whole.follow || whole.tail)
    talos.followDmesg("10.5.0.2", replay = false).toList()
    // The kernel's stream starts at its end: the read holds what came before.
    val fresh = dmesg(server)
    assertTrue(fresh.follow && fresh.tail)
  }

  private fun logs(server: FakeServer) = Machine.LogsRequest.parseFrom(Grpc.unframe(server.takeRequest().body!!.toByteArray()).single())

  private fun dmesg(server: FakeServer) = Machine.DmesgRequest.parseFrom(Grpc.unframe(server.takeRequest().body!!.toByteArray()).single())

  private fun data(text: String): ByteArray = Common.Data.newBuilder().setBytes(com.google.protobuf.ByteString.copyFromUtf8(text)).build().toByteArray()
}
