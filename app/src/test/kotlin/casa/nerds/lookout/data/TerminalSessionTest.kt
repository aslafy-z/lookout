package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ExecChannel
import casa.nerds.lookout.kube.KubeExec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TerminalSessionTest {

  private val server = MockWebServer()
  private var readOnly = false
  private var covered = true
  private val target = ExecTarget("media", "web-1", "app")

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun sessions() =
    ExecSessions(WriteGate { readOnly }, { covered }) { KubeExec(server.url("").toString().trimEnd('/'), OkHttpClient()) }

  /** A shell that prints a prompt, echoes what is typed with a secret after it, and exits with [code] once "exit" is typed. */
  private fun shell(code: Int): MockResponse =
    MockResponse.Builder()
      .webSocketUpgrade(
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(ExecChannel.frame(ExecChannel.STDOUT, "$ ".toByteArray()).toByteString())
          }

          override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val (channel, typed) = ExecChannel.unframe(bytes.toByteArray()) ?: return
            if (channel != ExecChannel.STDIN) return
            webSocket.send(ExecChannel.frame(ExecChannel.STDOUT, typed + "top-secret\r\n".toByteArray()).toByteString())
            if (typed.decodeToString() == "exit\n") {
              val status = if (code == 0) """{"status":"Success"}""" else """{"status":"Failure","reason":"NonZeroExitCode","details":{"causes":[{"reason":"ExitCode","message":"$code"}]}}"""
              webSocket.send(ExecChannel.frame(ExecChannel.ERROR, status.toByteArray()).toByteString())
              webSocket.close(1000, null)
            }
          }

          override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
          }
        }
      )
      .addHeader("Sec-WebSocket-Protocol", ExecChannel.V5)
      .build()

  @Test
  fun aTerminalSessionConnectsWhenCollectedAndEndsOnItsExitCode() = runTest {
    server.enqueue(shell(code = 3))
    val session = sessions().terminal(target, listOf("sh"))
    assertEquals(0, server.requestCount)

    val printed = StringBuilder()
    var end: TerminalEvent.End? = null
    var typed = 0
    session.events.collect { event ->
      when (event) {
        is TerminalEvent.Output -> {
          printed.append(event.bytes.decodeToString())
          if (typed == 0) assertTrue(session.write("cat /etc/token\n".toByteArray()))
          if (typed == 1) assertTrue(session.write("exit\n".toByteArray()))
          typed++
        }
        is TerminalEvent.End -> end = event
      }
    }
    assertEquals("/api/v1/namespaces/media/pods/web-1/exec?container=app&command=sh&stdin=true&stdout=true&tty=true", server.takeRequest().target)
    assertTrue(printed.contains("top-secret"))
    assertEquals(TerminalEvent.End(3), end)
  }

  @Test
  fun aReadOnlyClusterOpensNoTerminal() = runTest {
    readOnly = true
    val error = runCatching { sessions().terminal(target, listOf("sh")) }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun aClusterTurnedReadOnlyRefusesWhatIsTypedNext() = runTest {
    server.enqueue(shell(code = 0))
    val session = sessions().terminal(target, listOf("sh"))
    session.events.first()
    readOnly = true
    assertTrue(runCatching { session.write("rm -rf /data\n".toByteArray()) }.exceptionOrNull() is ReadOnlyException)
  }

  @Test
  fun aRefusedUpgradeEndsTheSessionInTheServersWords() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"pods \"web-1\" is forbidden"}"""))
    val session = sessions().terminal(target, listOf("sh"))
    assertEquals(TerminalEvent.End(null, "pods \"web-1\" is forbidden"), session.events.first())
  }

  @Test
  fun aTerminalOpensOnlyInAnOpenShellWindowAndTypingStopsWhenItCloses() = runTest {
    covered = false
    assertTrue(runCatching { sessions().terminal(target, listOf("sh")) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(0, server.requestCount)
    covered = true
    server.enqueue(shell(code = 0))
    val session = sessions().terminal(target, listOf("sh"))
    session.events.first()
    covered = false
    assertTrue(runCatching { session.write("rm -rf /data\n".toByteArray()) }.exceptionOrNull() is NotUnlockedException)
  }
}
