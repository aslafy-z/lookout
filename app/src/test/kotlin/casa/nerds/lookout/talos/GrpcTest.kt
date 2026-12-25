package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import org.junit.Assert.assertTrue
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class GrpcTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun grpc() = Grpc(server.url("").toString().trimEnd('/'), OkHttpClient())

  @Test
  fun streamsPingNoMoreOftenThanTalosAllows() {
    // apid takes grpc-go's default policy: a ping within 5 min of the last one is a strike, and the third closes the connection.
    assertTrue(grpc().streamHttp.pingIntervalMillis > 5 * 60 * 1000)
  }

  @Test
  fun framesAndUnframesMessages() {
    val framed = Grpc.frame(byteArrayOf(1, 2, 3)) + Grpc.frame(byteArrayOf(4))
    assertEquals(listOf(listOf<Byte>(1, 2, 3), listOf<Byte>(4)), Grpc.unframe(framed).map { it.toList() })
  }

  @Test
  fun returnsTheMessageAndSendsTheNodeHeader() = runTest {
    server.enqueue(
      MockResponse.Builder()
        // Trailers only travel with a chunked body over HTTP/1.1, which MockWebServer speaks.
        .chunkedBody(Buffer().write(Grpc.frame(byteArrayOf(9, 8))), 1024)
        .trailers(Headers.headersOf("grpc-status", "0"))
        .build()
    )
    val reply = grpc().unary("machine.MachineService/Version", byteArrayOf(), mapOf("node" to "10.5.0.3"))
    assertArrayEquals(byteArrayOf(9, 8), reply)
    val request = server.takeRequest()
    assertEquals("/machine.MachineService/Version", request.target)
    assertEquals("10.5.0.3", request.headers["node"])
    assertEquals("application/grpc", request.headers["content-type"])
  }

  @Test
  fun aPatientCallWaitsForAServerThatAnswersAtTheEndOfItsWork() = runTest {
    val grpc = Grpc(server.url("").toString().trimEnd('/'), OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build())
    for (patient in listOf(true, false)) {
      server.enqueue(MockResponse.Builder().headersDelay(1, TimeUnit.SECONDS).chunkedBody(Buffer().write(Grpc.frame(byteArrayOf(9))), 1024).trailers(Headers.headersOf("grpc-status", "0")).build())
      assertEquals(patient, runCatching { grpc.unary("machine.MachineService/EtcdDefragment", byteArrayOf(), once = true, patient = patient) }.isSuccess)
    }
  }

  @Test
  fun raisesTheGrpcStatusOfAHeadersOnlyFailure() = runTest {
    server.enqueue(MockResponse.Builder().addHeader("grpc-status", "7").addHeader("grpc-message", "access%20denied").build())
    val error = runCatching { grpc().unary("machine.MachineService/Reboot", byteArrayOf()) }.exceptionOrNull() as GrpcException
    assertEquals(7, error.code)
    assertEquals("access denied", error.en())
  }

  @Test
  fun aMessageKeepsItsPlusSignsAndOneThatDoesNotDecodeIsToldAsItCame() = runTest {
    for ((sent, told) in listOf("image%20v1.9.0+k3s1" to "image v1.9.0+k3s1", "100%" to "100%")) {
      server.enqueue(MockResponse.Builder().addHeader("grpc-status", "5").addHeader("grpc-message", sent).build())
      val error = runCatching { grpc().unary("machine.MachineService/Version", byteArrayOf()) }.exceptionOrNull() as GrpcException
      assertEquals(told, error.en())
    }
  }

  @Test
  fun aCancelledCallEndsAtOnceThoughTheServerNeverAnswers() {
    server.enqueue(MockResponse.Builder().headersDelay(30, TimeUnit.SECONDS).build())
    val started = System.nanoTime()
    val ended = runCatching { runBlocking { withTimeout(500) { grpc().unary("machine.MachineService/Version", byteArrayOf()) } } }.exceptionOrNull()
    val tookMs = (System.nanoTime() - started) / 1_000_000
    assertTrue("ended with $ended", ended is TimeoutCancellationException)
    assertTrue("took $tookMs ms", tookMs < 5_000)
  }
}
