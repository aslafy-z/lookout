package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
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
  fun raisesTheGrpcStatusOfAHeadersOnlyFailure() = runTest {
    server.enqueue(MockResponse.Builder().addHeader("grpc-status", "7").addHeader("grpc-message", "access%20denied").build())
    val error = runCatching { grpc().unary("machine.MachineService/Reboot", byteArrayOf()) }.exceptionOrNull() as GrpcException
    assertEquals(7, error.code)
    assertEquals("access denied", error.en())
  }
}
