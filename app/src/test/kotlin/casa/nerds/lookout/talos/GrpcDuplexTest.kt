package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketHandler
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okio.Buffer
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

class GrpcDuplexTest {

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
  fun readsFramesOneAtATimeAndStopsAtTheEnd() {
    val source = Buffer().write(Grpc.frame(byteArrayOf(1, 2))).write(Grpc.frame(byteArrayOf())).write(Grpc.frame(byteArrayOf(3)))
    assertEquals(listOf<Byte>(1, 2), Grpc.readFrame(source)!!.toList())
    assertEquals(emptyList<Byte>(), Grpc.readFrame(source)!!.toList())
    assertEquals(listOf<Byte>(3), Grpc.readFrame(source)!!.toList())
    assertNull(Grpc.readFrame(source))
  }

  @Test
  fun aCompressedFrameIsRefused() {
    val source = Buffer().writeByte(1).writeInt(0)
    assertEquals(-1, (runCatching { Grpc.readFrame(source) }.exceptionOrNull() as GrpcException).code)
  }

  @Test
  fun eachMessageGoesOutAsAFrameOfItsOwnWhileTheAnswerIsRead() = runTest {
    val seen = CopyOnWriteArrayList<String>()
    val halfClosed = CountDownLatch(1)
    server.enqueue(
      stream { source, sink ->
        // An echo: every frame is answered before the next one is read, so both directions are open at once.
        while (true) {
          val message = Grpc.readFrame(source) ?: break
          seen += message.decodeToString()
          sink.message("got ${message.decodeToString()}".toByteArray())
        }
        halfClosed.countDown()
        sink.message("bye".toByteArray())
      }
    )
    val call = grpc().duplex("machine.DebugService/ContainerRun", mapOf("node" to "10.5.0.2"))
    assertTrue(call.send("first".toByteArray()))
    val answers = mutableListOf<String>()
    call.messages.collect { answer ->
      answers += answer.decodeToString()
      when (answers.size) {
        1 -> assertTrue(call.send("second".toByteArray()))
        2 -> call.finish()
      }
    }

    assertEquals(listOf("got first", "got second", "bye"), answers)
    assertEquals(listOf("first", "second"), seen)
    assertTrue(halfClosed.await(5, TimeUnit.SECONDS))
    assertFalse(call.send("late".toByteArray()))
    val request = server.takeRequest()
    assertEquals("/machine.DebugService/ContainerRun", request.target)
    assertEquals("10.5.0.2", request.headers["node"])
    assertEquals("application/grpc", request.headers["content-type"])
    assertEquals("trailers", request.headers["te"])
  }

  @Test
  fun aRefusedCallFailsWithItsStatus() = runTest {
    server.enqueue(MockResponse.Builder().doNotReadRequestBody().addHeader("grpc-status", "7").addHeader("grpc-message", "not%20authorized").build())
    val call = grpc().duplex("machine.DebugService/ContainerRun")
    call.send(byteArrayOf(1))
    val error = runCatching { call.messages.toList() }.exceptionOrNull() as GrpcException
    assertEquals(7, error.code)
    assertEquals("not authorized", error.en())
  }
}
