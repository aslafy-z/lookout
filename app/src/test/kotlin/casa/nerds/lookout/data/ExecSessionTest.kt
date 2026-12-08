package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ExecChannel
import casa.nerds.lookout.kube.KubeExec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ExecSessionTest {

  private val server = MockWebServer()
  private var readOnly = false
  private var covered = true
  private val target = ExecTarget("media", "web-1", "app")

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun sessions() =
    ExecSessions(WriteGate { readOnly }, { covered }) { KubeExec(server.url("").toString().trimEnd('/'), OkHttpClient()) }

  /** A command that prints [frames] and, with [end], closes; without, it keeps running. */
  private fun command(vararg frames: ByteArray, end: Boolean = true): MockResponse =
    MockResponse.Builder()
      .webSocketUpgrade(
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            frames.forEach { webSocket.send(it.toByteString()) }
            if (end) webSocket.close(1000, null)
          }
        }
      )
      .addHeader("Sec-WebSocket-Protocol", ExecChannel.V5)
      .build()

  private fun exit(code: Int) =
    ExecChannel.frame(
      ExecChannel.ERROR,
      (if (code == 0) """{"status":"Success"}""" else """{"status":"Failure","reason":"NonZeroExitCode","details":{"causes":[{"reason":"ExitCode","message":"$code"}]}}""").toByteArray(),
    )

  @Test
  fun eachLineRunsAsACommandOfItsOwnAndEndsOnItsExitCode() = runTest {
    server.enqueue(command(ExecChannel.frame(ExecChannel.STDOUT, "top-secret\nno newline".toByteArray()), ExecChannel.frame(ExecChannel.STDERR, "careful\n".toByteArray()), exit(0)))
    server.enqueue(command(exit(1)))
    val session = sessions().open(target, listOf("sh", "-c"))
    val first = session.run("cat /etc/token").toList()
    assertEquals(
      listOf(ShellEvent.Line("top-secret", stderr = false), ShellEvent.Line("careful", stderr = true), ShellEvent.Line("no newline", stderr = false), ShellEvent.End(0)),
      first,
    )
    assertEquals("/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&command=-c&command=cat%20%2Fetc%2Ftoken&stdout=true&stderr=true", server.takeRequest().target)

    assertEquals(listOf<ShellEvent>(ShellEvent.End(1)), session.run("false").toList())
  }

  @Test
  fun aReadOnlyClusterOpensNoSession() = runTest {
    readOnly = true
    val error = runCatching { sessions().open(target, listOf("sh", "-c")) }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun aClusterTurnedReadOnlyRefusesTheNextLine() = runTest {
    val session = sessions().open(target, listOf("sh", "-c"))
    readOnly = true
    val error = runCatching { session.run("touch /data/marker").toList() }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun aRefusedUpgradeEndsTheLineInTheServersWords() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"pods \"web-1\" is forbidden"}"""))
    val session = sessions().open(target, listOf("sh", "-c"))
    assertEquals(listOf<ShellEvent>(ShellEvent.End(null, "pods \"web-1\" is forbidden")), session.run("id").toList())
  }

  @Test
  fun linesAreCutOnNewlinesAndDecodedWhole() {
    val buffer = LineBuffer()
    val bytes = "héllo\r\nwörld\nrest".toByteArray()
    // The first read ends between the two bytes of "é".
    assertEquals(emptyList<String>(), buffer.feed(bytes.copyOfRange(0, 2)))
    assertEquals(listOf("héllo", "wörld"), buffer.feed(bytes.copyOfRange(2, bytes.size)))
    assertEquals("rest", buffer.rest())
    assertNull(buffer.rest())
  }

  @Test
  fun aSessionOpensAndRunsOnlyInAnOpenShellWindow() = runTest {
    covered = false
    assertTrue(runCatching { sessions().open(target, listOf("sh", "-c")) }.exceptionOrNull() is NotUnlockedException)
    covered = true
    val session = sessions().open(target, listOf("sh", "-c"))
    // The window ended (idle, app lock) while the screen kept the session: the next line is refused.
    covered = false
    assertTrue(runCatching { session.run("rm -rf /data").toList() }.exceptionOrNull() is NotUnlockedException)
    assertEquals(0, server.requestCount)
  }
}
