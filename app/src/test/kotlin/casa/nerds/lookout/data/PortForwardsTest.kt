package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ExecChannel
import casa.nerds.lookout.kube.KubePortForward
import casa.nerds.lookout.kube.PortForwardChannel
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class PortForwardsTest {

  private val server = MockWebServer()
  private val forwards = PortForwards({ 1_000L }, lingerMs = 200)
  private var readOnly = false
  private val target = ForwardTarget("media", "web-1", 8080, scheme = "http")

  @Before fun start() = server.start()

  @After
  fun stop() {
    forwards.stopAll()
    server.close()
  }

  private fun cluster(again: suspend (ForwardTarget) -> ForwardTarget? = { null }) = ClusterForwards("file/home", WriteGate { readOnly }, again) { KubePortForward(server.url("").toString().trimEnd('/'), OkHttpClient()) }

  /**
   * An API server whose node opens both channels of [port] with its number, then answers every
   * data message with `echo:` and what it got, [answerAfterMs] later, and [thenClose]s as a pod
   * done answering does, or sends [error] on the error channel.
   */
  private fun node(port: Int = 8080, error: String? = null, answerAfterMs: Long = 0, thenClose: Boolean = false): MockResponse =
    MockResponse.Builder()
      .webSocketUpgrade(
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(PortForwardChannel.header(0, port).toByteString())
            webSocket.send(PortForwardChannel.header(1, port).toByteString())
            if (error != null) webSocket.send(ExecChannel.frame(1, error.toByteArray()).toByteString())
          }

          override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val (channel, data) = ExecChannel.unframe(bytes.toByteArray()) ?: return
            if (channel != 0) return
            Thread.sleep(answerAfterMs)
            webSocket.send(ExecChannel.frame(0, "echo:".toByteArray() + data).toByteString())
            if (thenClose) webSocket.close(1000, null)
          }

          override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
          }
        }
      )
      .addHeader("Sec-WebSocket-Protocol", PortForwardChannel.PROTOCOL)
      .build()

  private fun connect(forward: PortForward): Socket = Socket(PortForwards.LOOPBACK, forward.localPort).apply { soTimeout = 5_000 }

  private fun Socket.say(text: String) {
    getOutputStream().write(text.toByteArray())
    getOutputStream().flush()
  }

  private fun Socket.hear(length: Int): String = String(getInputStream().readNBytes(length))

  /**
   * Nothing of [forward] answers on its port any more. The port is free again, and another
   * process on the host (a parallel test run) may take it at once, so a refused connection is
   * not the only right answer: a connection that does not echo is one too.
   */
  private fun assertNotRelayed(forward: PortForward) {
    val socket = runCatching { connect(forward).apply { soTimeout = 1_000 } }.getOrNull() ?: return
    socket.use { s ->
      val _ = runCatching { s.say("hi") }
      assertNotEquals("echo:hi", runCatching { s.hear(7) }.getOrNull())
    }
  }

  private fun eventually(what: () -> Boolean) {
    val until = System.currentTimeMillis() + 5_000
    while (!what()) {
      if (System.currentTimeMillis() > until) throw AssertionError("Still not true after 5 s")
      Thread.sleep(10)
    }
  }

  private fun running() = forwards.running.value

  private fun ClusterForwards.startNow(forwards: PortForwards, target: ForwardTarget, localPort: Int?) = runBlocking { start(forwards, target, freshProof(), localPort) }

  @Test
  fun aConnectionToTheLocalPortIsRelayedToThePodsPort() {
    server.enqueue(node())
    val forward = cluster().startNow(forwards, target, localPort = 0)

    assertEquals(listOf(forward), running())
    assertEquals("home", forward.cluster)
    assertEquals("127.0.0.1:${forward.localPort}", forward.address)
    assertEquals("http://127.0.0.1:${forward.localPort}", forward.url)
    assertEquals("web-1:8080", forward.name)
    assertEquals(1_000L, forward.startedAt)

    connect(forward).use { socket ->
      socket.say("GET / HTTP/1.1\r\n")
      assertEquals("echo:GET / HTTP/1.1\r\n", socket.hear(21))
      socket.say("\r\n")
      assertEquals("echo:\r\n", socket.hear(7))
      assertEquals(1, running().single().open)
    }

    val request = server.takeRequest()
    assertEquals("/api/v1/namespaces/media/pods/web-1/portforward?ports=8080", request.target)
    assertEquals("v4.channel.k8s.io", request.headers["Sec-WebSocket-Protocol"])
    assertEquals("websocket", request.headers["Upgrade"])
    eventually { running().single().open == 0 }
    assertEquals(1, running().single().served)
    assertNull(running().single().problem)
  }

  @Test
  fun eachConnectionGetsATunnelOfItsOwn() {
    server.enqueue(node())
    server.enqueue(node())
    val forward = cluster().startNow(forwards, target, localPort = 0)
    connect(forward).use { one ->
      connect(forward).use { two ->
        one.say("one")
        two.say("two")
        assertEquals("echo:one", one.hear(8))
        assertEquals("echo:two", two.hear(8))
        assertEquals(2, running().single().open)
      }
    }
    assertEquals(2, server.requestCount)
  }

  @Test
  fun whatThePodAnswersStillArrivesAfterTheLocalSideIsDoneSending() {
    server.enqueue(node())
    val forward = cluster().startNow(forwards, target, localPort = 0)
    connect(forward).use { socket ->
      socket.say("bye")
      socket.shutdownOutput()
      assertEquals("echo:bye", socket.hear(8))
      assertEquals(-1, socket.getInputStream().read())
    }
  }

  @Test
  fun anAnswerThatComesAfterTheLocalSideIsDoneSendingIsNotCutShort() {
    val patient = PortForwards(lingerMs = 10_000)
    try {
      server.enqueue(node(answerAfterMs = 400, thenClose = true))
      val forward = ClusterForwards("file/home", WriteGate { false }) { KubePortForward(server.url("").toString().trimEnd('/'), OkHttpClient()) }.startNow(patient, target, localPort = 0)
      connect(forward).use { socket ->
        socket.say("late")
        socket.shutdownOutput()
        assertEquals("echo:late", socket.hear(9))
        assertEquals(-1, socket.getInputStream().read())
      }
    } finally {
      patient.stopAll()
    }
  }

  @Test
  fun theListenerIsOnTheLoopbackAddressOnly() {
    server.enqueue(node())
    val forward = cluster().startNow(forwards, target, localPort = 0)
    val outside = NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.asSequence() }.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
    assumeTrue("This machine has no address but its loopback", outside != null)
    assertThrows(IOException::class.java) { Socket().use { it.connect(InetSocketAddress(outside, forward.localPort), 2_000) } }
    connect(forward).close()
  }

  @Test
  fun anErrorOfTheNodeClosesTheConnectionAndIsKeptAsTheProblem() {
    server.enqueue(node(error = "failed to connect to localhost:8080 inside namespace: connection refused"))
    val forward = cluster().startNow(forwards, target, localPort = 0)
    connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
    eventually { running().single().problem == "failed to connect to localhost:8080 inside namespace: connection refused" }
    assertEquals(0, running().single().open)
  }

  @Test
  fun aRefusedUpgradeClosesTheConnectionWithTheApiServersAnswer() {
    server.enqueue(MockResponse.Builder().code(403).body("""{"kind":"Status","message":"pods \"web-1\" is forbidden: cannot create resource \"pods/portforward\""}""").build())
    val forward = cluster().startNow(forwards, target, localPort = 0)
    connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
    eventually { running().single().problem == "pods \"web-1\" is forbidden: cannot create resource \"pods/portforward\"" }
  }

  @Test
  fun anotherProtocolThanTheOneAskedIsRefused() {
    server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {}).addHeader("Sec-WebSocket-Protocol", "v5.channel.k8s.io").build())
    val forward = cluster().startNow(forwards, target, localPort = 0)
    connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
    eventually { running().single().problem?.contains("v5.channel.k8s.io") == true }
  }

  @Test
  fun stoppingClosesTheListenerAndEveryConnection() {
    server.enqueue(node())
    val forward = cluster().startNow(forwards, target, localPort = 0)
    connect(forward).use { socket ->
      socket.say("hi")
      assertEquals("echo:hi", socket.hear(7))
      forwards.stop(forward.id)
      assertEquals(-1, socket.getInputStream().read())
    }
    assertEquals(emptyList<PortForward>(), running())
    assertNotRelayed(forward)
  }

  @Test
  fun aReadOnlyClusterRefusesBeforeAPortIsOpened() {
    readOnly = true
    assertThrows(ReadOnlyException::class.java) { cluster().startNow(forwards, target, localPort = 0) }
    assertEquals(emptyList<PortForward>(), running())
    assertEquals(0, server.requestCount)
  }

  @Test
  fun aClusterSetReadOnlyEndsItsForwardAtTheNextConnection() {
    val forward = cluster().startNow(forwards, target, localPort = 0)
    readOnly = true
    connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
    eventually { running().isEmpty() }
    assertEquals(0, server.requestCount)
    assertNotRelayed(forward)
  }

  @Test
  fun theLocalPortIsTheOneAskedThenTheTargetsThenAnyFreeOne() {
    // A port found free can be taken by another process before the forward binds it: then the
    // forward is on another port, and the test asks again for a new free one.
    val asked =
      (1..5).firstNotNullOfOrNull {
        val free = ServerSocket(0).use { it.localPort }
        val forward = cluster().startNow(forwards, target.copy(port = 80), localPort = free)
        if (forward.localPort == free) {
          forward
        } else {
          forwards.stop(forward.id)
          null
        }
      } ?: throw AssertionError("No forward on the port it asked for in 5 tries")
    // The port asked for is taken now, by the forward: the system picks another.
    val again = cluster().startNow(forwards, target.copy(port = 80), localPort = asked.localPort)
    assertTrue(again.localPort != asked.localPort && again.localPort >= 1024)
    assertEquals(listOf(asked.id, again.id), running().map { it.id })
  }

  @Test
  fun aForwardAskedThroughAServiceIsNamedAfterIt() {
    val forward = cluster().startNow(forwards, ForwardTarget("media", "web-1", 8080, service = "web", servicePort = 80), localPort = 0)
    assertEquals("svc/web:80", forward.name)
    assertNull(forward.url)
  }

  @Test
  fun removingAClusterStopsItsForwardsOnly() {
    val mine = cluster().startNow(forwards, target, localPort = 0)
    val other = ClusterForwards("other/lab", WriteGate { false }) { throw IllegalStateException("never asked") }.startNow(forwards, target, localPort = 0)
    forwards.stopClusters(listOf("file/home"))
    assertEquals(listOf(other.id), running().map { it.id })
    assertFalse(running().any { it.id == mine.id })
  }

  @Test
  fun aForwardStartsOnlyWithAFreshProofTakenOnce() {
    assertThrows(NotUnlockedException::class.java) { runBlocking { cluster().start(forwards, target, null, localPort = 0) } }
    val used = freshProof()
    runBlocking { cluster().start(forwards, target, used, localPort = 0) }
    assertThrows(NotUnlockedException::class.java) { runBlocking { cluster().start(forwards, target, used, localPort = 0) } }
    assertEquals(1, running().size)
    assertEquals(0, server.requestCount)
  }

  private val missing = MockResponse.Builder().code(404).body("""{"kind":"Status","code":404,"message":"pods \"web-1\" not found"}""").build()
  private val behind = target.copy(service = "web", servicePort = 80)

  @Test
  fun aForwardToAServiceGoesOnWithAnotherReadyPodWhenItsOwnIsGone() {
    server.enqueue(missing)
    server.enqueue(node())
    server.enqueue(node())
    var asked = 0
    val forward = cluster { asked++; it.copy(pod = "web-2") }.startNow(forwards, behind, localPort = 0)
    connect(forward).use { socket ->
      socket.say("hi")
      assertEquals("nothing the local side sent is lost", "echo:hi", socket.hear(7))
    }
    connect(forward).use { socket ->
      socket.say("yo")
      assertEquals("echo:yo", socket.hear(7))
    }
    assertEquals(listOf("web-1", "web-2", "web-2"), List(3) { server.takeRequest().target.substringAfter("/pods/").substringBefore("/") })
    assertEquals("the next connections go there at once", 1, asked)
    assertEquals("web-2", running().single().target.pod)
    assertEquals("svc/web:80", running().single().name)
    assertNull(running().single().problem)
  }

  @Test
  fun aForwardWithNoReadyPodBehindSaysSoUntilOneIsThere() {
    server.enqueue(missing)
    server.enqueue(missing)
    server.enqueue(node())
    var pod: String? = null
    val forward = cluster { t -> pod?.let { t.copy(pod = it) } }.startNow(forwards, behind, localPort = 0)
    connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
    eventually { running().single().let { it.lost && it.problem == Words.say(txt(R.string.forward_none_ready)) && it.open == 0 } }
    pod = "web-3"
    connect(forward).use { socket ->
      socket.say("hi")
      assertEquals("echo:hi", socket.hear(7))
      assertFalse(running().single().lost)
      assertNull(running().single().problem)
    }
  }

  @Test
  fun aForwardWithNoReadyPodFindsOneWithoutAConnection() {
    val looking = PortForwards(lookMs = 50)
    server.enqueue(missing)
    var asked = 0
    var pod: String? = null
    val forward = cluster { t -> asked++; pod?.let { t.copy(pod = it) } }.startNow(looking, behind, localPort = 0)
    try {
      connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
      eventually { looking.running.value.single().lost && asked >= 2 }
      pod = "web-3"
      eventually { looking.running.value.single().let { !it.lost && it.problem == null && it.target.pod == "web-3" } }
      val then = asked
      Thread.sleep(200)
      assertEquals("found: it looks no more", then, asked)
    } finally {
      looking.stopAll()
    }
  }

  @Test
  fun aForwardToAPodByNameSaysThePodIsGone() {
    server.enqueue(missing)
    val forward = cluster { throw AssertionError("another pod is not what was asked") }.startNow(forwards, target, localPort = 0)
    connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
    eventually { running().single().problem == Words.say(txt(R.string.forward_pod_gone, "web-1")) }
    assertTrue(running().single().lost)
  }

  @Test
  fun aPortTheNodeCannotReachHasTheNextConnectionLookForAReadyPod() {
    server.enqueue(node(error = "failed to connect to localhost:8080 inside namespace: connection refused"))
    server.enqueue(node())
    val forward = cluster { it.copy(pod = "web-2") }.startNow(forwards, behind, localPort = 0)
    connect(forward).use { socket -> assertEquals(-1, socket.getInputStream().read()) }
    eventually { running().single().problem != null }
    connect(forward).use { socket ->
      socket.say("hi")
      assertEquals("echo:hi", socket.hear(7))
      assertNull("the pod answered: the failure before is over", running().single().problem)
    }
    assertEquals("web-2", running().single().target.pod)
  }

  @Test
  fun aForwardAskedOnAWorkloadIsNamedAfterIt() {
    val forward = cluster().startNow(forwards, target.copy(workload = WorkloadRef("Deployment", "media", "web")), localPort = 0)
    assertEquals("deploy/web:8080", forward.name)
  }
}
