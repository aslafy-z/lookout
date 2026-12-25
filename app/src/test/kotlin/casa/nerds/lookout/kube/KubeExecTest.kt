package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KubeExecTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun exec() = KubeExec(server.url("").toString().trimEnd('/'), OkHttpClient())

  /** An API server that answers the upgrade with [protocol] and sends [frames], then closes. */
  private fun upgrade(protocol: String?, vararg frames: ByteArray): MockResponse =
    MockResponse.Builder()
      .webSocketUpgrade(
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            frames.forEach { webSocket.send(it.toByteString()) }
            webSocket.close(1000, null)
          }
        }
      )
      .apply { if (protocol != null) addHeader("Sec-WebSocket-Protocol", protocol) }
      .build()

  @Test
  fun theExecUrlRepeatsCommandForEachArgument() {
    assertEquals(
      "/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&command=-c&command=ls%20-l%20%2Ftmp%20%26%26%20echo%20%24HOME&stdout=true&stderr=true",
      KubeExec.path("media", "web-1", "app", listOf("sh", "-c", "ls -l /tmp && echo \$HOME")),
    )
  }

  @Test
  fun upgradesOfferingV5ThenV4AndReadsTheChannels() = runTest {
    server.enqueue(
      upgrade(
        ExecChannel.V5,
        ExecChannel.frame(ExecChannel.STDOUT, ByteArray(0)),
        ExecChannel.frame(ExecChannel.STDOUT, "bin\netc\n".toByteArray()),
        ExecChannel.frame(ExecChannel.STDERR, "ls: /nope: No such file\n".toByteArray()),
        ExecChannel.frame(ExecChannel.ERROR, """{"status":"Failure","reason":"NonZeroExitCode","details":{"causes":[{"reason":"ExitCode","message":"1"}]}}""".toByteArray()),
      )
    )
    val events = exec().run("media", "web-1", "app", listOf("sh", "-c", "ls / /nope")).toList()

    val request = server.takeRequest()
    assertEquals("/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&command=-c&command=ls%20%2F%20%2Fnope&stdout=true&stderr=true", request.target)
    assertEquals("v5.channel.k8s.io, v4.channel.k8s.io", request.headers["Sec-WebSocket-Protocol"])
    assertEquals("websocket", request.headers["Upgrade"])

    assertEquals(3, events.size)
    val out = events[0] as ExecEvent.Output
    assertFalse(out.stderr)
    assertEquals("bin\netc\n", out.bytes.decodeToString())
    val err = events[1] as ExecEvent.Output
    assertTrue(err.stderr)
    assertEquals("ls: /nope: No such file\n", err.bytes.decodeToString())
    assertEquals(ExecEvent.Exit(ExecStatus.Exit(1)), events[2])
  }

  @Test
  fun anOlderServerAnswersV4() = runTest {
    server.enqueue(upgrade(ExecChannel.V4, ExecChannel.frame(ExecChannel.ERROR, """{"status":"Success"}""".toByteArray())))
    assertEquals(listOf<ExecEvent>(ExecEvent.Exit(ExecStatus.Success)), exec().run("a", "b", "c", listOf("true")).toList())
  }

  @Test
  fun aServerThatChoosesNoKnownProtocolIsRefused() = runTest {
    server.enqueue(upgrade(null, ExecChannel.frame(ExecChannel.ERROR, """{"status":"Success"}""".toByteArray())))
    val error = runCatching { exec().run("a", "b", "c", listOf("true")).toList() }.exceptionOrNull()
    assertTrue(error is java.io.IOException)
    assertTrue(error!!.en().contains("exec protocol"))
  }

  @Test
  fun aSocketClosedBeforeTheStatusIsADrop() = runTest {
    server.enqueue(upgrade(ExecChannel.V5, ExecChannel.frame(ExecChannel.STDOUT, "partial".toByteArray())))
    val error = runCatching { exec().run("a", "b", "c", listOf("sleep", "30")).toList() }.exceptionOrNull()
    assertTrue(error is java.io.IOException)
    assertFalse(error is KubeApiException)
  }

  @Test
  fun aRefusalBeforeTheUpgradeCarriesTheServerMessage() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"pods \"web-1\" is forbidden: cannot create resource \"pods/exec\""}"""))
    val error = runCatching { exec().run("media", "web-1", "app", listOf("sh")).toList() }.exceptionOrNull() as KubeApiException
    assertEquals(403, error.code)
    assertEquals("pods \"web-1\" is forbidden: cannot create resource \"pods/exec\"", error.en())
  }

  /**
   * An API server running a shell: it prints a prompt, keeps every message it gets in [received]
   * (an empty one for the client's close), and ends the command once "exit" is typed.
   */
  private fun shell(protocol: String, received: LinkedBlockingQueue<ByteArray>): MockResponse =
    MockResponse.Builder()
      .webSocketUpgrade(
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(ExecChannel.frame(ExecChannel.STDOUT, "$ ".toByteArray()).toByteString())
          }

          override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            received.add(bytes.toByteArray())
            if (bytes.toByteArray().contentEquals(ExecChannel.frame(ExecChannel.STDIN, "exit\n".toByteArray()))) {
              webSocket.send(ExecChannel.frame(ExecChannel.ERROR, """{"status":"Success"}""".toByteArray()).toByteString())
              webSocket.close(1000, null)
            }
          }

          override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            received.add(ByteArray(0))
            webSocket.close(1000, null)
          }
        }
      )
      .addHeader("Sec-WebSocket-Protocol", protocol)
      .build()

  private fun LinkedBlockingQueue<ByteArray>.next(): ByteArray = poll(5, TimeUnit.SECONDS) ?: error("The server got nothing more")

  @Test
  fun aTerminalAsksForStdinAndATtyAndNoSeparateStderr() {
    assertEquals(
      "/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&stdin=true&stdout=true&tty=true",
      KubeExec.path("media", "web-1", "app", listOf("sh"), tty = true),
    )
  }

  @Test
  fun aTerminalSendsItsSizeFirstThenEveryNewSizeAndWhatIsTyped() = runTest {
    val received = LinkedBlockingQueue<ByteArray>()
    server.enqueue(shell(ExecChannel.V5, received))
    val tty = exec().tty("media", "web-1", "app", listOf("sh"))
    assertFalse(tty.write("too early".toByteArray()))
    tty.resize(columns = 100, rows = 30)
    val events = mutableListOf<ExecEvent>()
    tty.events.collect { event ->
      events += event
      if (event is ExecEvent.Output) {
        tty.resize(columns = 100, rows = 30)
        tty.resize(columns = 48, rows = 12)
        assertTrue(tty.write("exit\n".toByteArray()))
      }
    }

    assertEquals("/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&stdin=true&stdout=true&tty=true", server.takeRequest().target)
    assertArrayEquals(ExecChannel.resize(columns = 100, rows = 30), received.next())
    assertArrayEquals(ExecChannel.resize(columns = 48, rows = 12), received.next())
    assertArrayEquals(ExecChannel.frame(ExecChannel.STDIN, "exit\n".toByteArray()), received.next())
    assertEquals("$ ", (events.first() as ExecEvent.Output).bytes.decodeToString())
    assertEquals(ExecEvent.Exit(ExecStatus.Success), events.last())
    // The command ended by itself: nothing is typed after it, the socket just closes.
    assertEquals(0, received.next().size)
  }

  @Test
  fun leavingATerminalClosesStdinWithTheV5Message() = runTest {
    val received = LinkedBlockingQueue<ByteArray>()
    server.enqueue(shell(ExecChannel.V5, received))
    exec().tty("media", "web-1", "app", listOf("sh")).events.first()
    assertArrayEquals(ExecChannel.close(ExecChannel.STDIN), received.next())
    assertEquals(0, received.next().size)
  }

  @Test
  fun v4HasNoMessageToCloseStdinSoOnlyTheSocketCloses() = runTest {
    val received = LinkedBlockingQueue<ByteArray>()
    server.enqueue(shell(ExecChannel.V4, received))
    exec().tty("media", "web-1", "app", listOf("sh")).events.first()
    assertEquals(0, received.next().size)
  }

  @Test
  fun leavingATerminalThatStillConnectsDropsTheConnection() = runTest {
    val received = LinkedBlockingQueue<ByteArray>()
    server.enqueue(shell(ExecChannel.V5, received).newBuilder().headersDelay(1, TimeUnit.SECONDS).build())
    val opening = launch(Dispatchers.IO) { exec().tty("media", "web-1", "app", listOf("sh")).events.collect {} }
    assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
    opening.cancelAndJoin()
    // Neither stdin nor the socket is closed in good order: no shell was there to see it.
    assertNull(withContext(Dispatchers.IO) { received.poll(2, TimeUnit.SECONDS) })
  }

  @Test
  fun hangingUpTypesCtrlCThenCtrlDBeforeTheSocketCloses() = runTest {
    val received = LinkedBlockingQueue<ByteArray>()
    server.enqueue(shell(ExecChannel.V5, received))
    val tty = exec().tty("media", "web-1", "app", listOf("sh"))
    tty.hangUp()
    assertEquals(0, server.requestCount)
    tty.events.onEach { tty.hangUp() }.first()
    assertArrayEquals(ExecChannel.frame(ExecChannel.STDIN, byteArrayOf(0x03)), received.next())
    assertArrayEquals(ExecChannel.frame(ExecChannel.STDIN, byteArrayOf(0x04)), received.next())
    assertArrayEquals(ExecChannel.close(ExecChannel.STDIN), received.next())
    assertEquals(0, received.next().size)
  }

  @Test
  fun asksWhetherExecMayBeCreated() = runTest {
    server.enqueue(MockResponse(body = """{"kind":"SelfSubjectAccessReview","status":{"allowed":true}}"""))
    server.enqueue(MockResponse(body = """{"status":{"allowed":false,"reason":"RBAC: no rule allows it"}}"""))
    assertEquals(ExecAccess(true, null), exec().mayExec("media"))
    assertEquals(ExecAccess(false, "RBAC: no rule allows it"), exec().mayExec("media"))
    val request = server.takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/apis/authorization.k8s.io/v1/selfsubjectaccessreviews", request.target)
    assertEquals(
      """{"apiVersion":"authorization.k8s.io/v1","kind":"SelfSubjectAccessReview","spec":{"resourceAttributes":{"namespace":"media","verb":"create","resource":"pods","subresource":"exec"}}}""",
      request.body!!.utf8(),
    )
  }
}
