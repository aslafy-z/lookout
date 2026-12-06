package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import casa.nerds.lookout.kube.ExecEvent
import casa.nerds.lookout.kube.ExecStatus
import dev.talos.api.machine.Debug
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketHandler
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okio.BufferedSink
import okio.BufferedSource
import okio.Socket
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TalosDebugTtyTest {

  private val server = MockWebServer()

  @Before
  fun start() {
    // A duplex call needs HTTP/2, which MockWebServer speaks in clear text when both sides know it beforehand.
    server.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
    server.start()
  }

  @After fun stop() = server.close()

  private fun grpc() = Grpc(server.url("").toString().trimEnd('/'), OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)).build())

  /** Answers a call with [handler], which reads the frames sent to it and writes its own. The status comes with the headers, where the client looks first. */
  private fun stream(handler: (BufferedSource, BufferedSink) -> Unit): MockResponse =
    MockResponse.Builder()
      // A stream has no length to announce.
      .removeHeader("Content-Length")
      .addHeader("grpc-status", "0")
      .socketHandler(
        object : SocketHandler {
          override fun handle(socket: Socket) {
            val source = socket.source.buffer()
            val sink = socket.sink.buffer()
            handler(source, sink)
            sink.close()
          }
        }
      )
      .build()

  private fun BufferedSink.message(bytes: ByteArray) {
    write(Grpc.frame(bytes))
    flush()
  }

  @Test
  fun aDebugContainerGetsItsSpecThenWhatIsTypedAndEndsWithItsExitCode() = runTest {
    val run = TalosDebugRun("10.5.0.2", "busybox:stable", DebugProfile.PRIVILEGED, listOf("sh"))
    val received = CopyOnWriteArrayList<Debug.DebugContainerRunRequest>()
    server.enqueue(
      stream { source, sink ->
        received += Debug.DebugContainerRunRequest.parseFrom(Grpc.readFrame(source))
        sink.message(Debug.DebugContainerRunResponse.newBuilder().setStdoutData(com.google.protobuf.ByteString.copyFromUtf8("/ # ")).build().toByteArray())
        // The resize sent before the connect, then what is typed at the prompt.
        received += Debug.DebugContainerRunRequest.parseFrom(Grpc.readFrame(source))
        received += Debug.DebugContainerRunRequest.parseFrom(Grpc.readFrame(source))
        sink.message(Debug.DebugContainerRunResponse.newBuilder().setExitCode(3).build().toByteArray())
        // The machine ends the call once the client has ended its side.
        assertNull(Grpc.readFrame(source))
      }
    )
    val tty = TalosDebugTty(grpc().duplex(TalosDebug.RUN, mapOf("node" to "10.5.0.2")), TalosDebug.spec(run, "docker.io/library/busybox:stable"))
    assertFalse(tty.write("too early".toByteArray()))
    tty.resize(80, 24)
    val printed = StringBuilder()
    var exit: ExecStatus? = null
    tty.events.collect { event ->
      when (event) {
        is ExecEvent.Output -> {
          assertFalse(event.stderr)
          printed.append(event.bytes.decodeToString())
          assertTrue(tty.write("exit 3\n".toByteArray()))
        }
        is ExecEvent.Exit -> exit = event.status
      }
    }

    assertEquals("/ # ", printed.toString())
    assertEquals(ExecStatus.Exit(3), exit)
    assertFalse(tty.write("after".toByteArray()))
    assertEquals(TalosDebug.spec(run, "docker.io/library/busybox:stable"), received[0])
    assertEquals(TalosDebug.resize(80, 24), received[1])
    assertEquals("exit 3\n", received[2].stdinData.toStringUtf8())
  }

  @Test
  fun aRefusedDebugContainerSaysWhichRoleItTakes() = runTest {
    server.enqueue(MockResponse.Builder().doNotReadRequestBody().addHeader("grpc-status", "7").addHeader("grpc-message", "rpc error: code = PermissionDenied desc = not authorized").build())
    val tty = TalosDebugTty(grpc().duplex(TalosDebug.RUN), TalosDebug.spec(TalosDebugRun(null, "busybox:stable", DebugProfile.PRIVILEGED, listOf("sh")), "busybox:stable"))
    val error = runCatching { tty.events.toList() }.exceptionOrNull()
    assertTrue(error!!.en().contains("os:admin"))
  }
}
