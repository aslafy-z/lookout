package casa.nerds.lookout.talos

import java.net.ServerSocket
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TalosEndpointsTest {
  private val one = MockWebServer()
  private val two = MockWebServer()

  @Before
  fun start() {
    one.start()
    two.start()
  }

  @After
  fun stop() {
    one.close()
    two.close()
  }

  /** An address nothing listens at. */
  private val off: HttpUrl = ServerSocket(0).use { "http://127.0.0.1:${it.localPort}/".toHttpUrl() }

  private fun answer(byte: Byte) = MockResponse.Builder().chunkedBody(Buffer().write(Grpc.frame(byteArrayOf(byte))), 1024).trailers(Headers.headersOf("grpc-status", "0")).build()

  private fun grpc(endpoints: TalosEndpoints, first: HttpUrl) = Grpc(first.toString().trimEnd('/'), endpoints.on(OkHttpClient()))

  @Test
  fun theNextEndpointTakesTheCallAndKeepsTheOnesAfter() = runTest {
    val endpoints = TalosEndpoints(listOf(off, two.url("/")))
    val grpc = grpc(endpoints, off)
    two.enqueue(answer(1))
    two.enqueue(answer(2))
    assertArrayEquals(byteArrayOf(1), grpc.unary("machine.MachineService/Version", byteArrayOf(), mapOf("node" to "10.5.0.3")))
    assertEquals(1, endpoints.current)
    assertArrayEquals(byteArrayOf(2), grpc.unary("machine.MachineService/Version", byteArrayOf()))
    val request = two.takeRequest()
    assertEquals("/machine.MachineService/Version", request.target)
    assertEquals("10.5.0.3", request.headers["node"])
  }

  @Test
  fun theOneInUseIsLeftForTheFirstWhenItGoesOff() = runTest {
    val endpoints = TalosEndpoints(listOf(off, two.url("/"), one.url("/")))
    val grpc = grpc(endpoints, off)
    two.enqueue(answer(1))
    grpc.unary("machine.MachineService/Version", byteArrayOf())
    two.close()
    one.enqueue(answer(2))
    // The connection kept to the one that went off may fail a call first, which is not sent again.
    val _ = runCatching { grpc.unary("machine.MachineService/Version", byteArrayOf()) }.getOrElse { grpc.unary("machine.MachineService/Version", byteArrayOf()) }
    assertEquals(2, endpoints.current)
  }

  @Test
  fun aCallTheMachineMayHaveReceivedIsNotSentToAnother() = runTest {
    val endpoints = TalosEndpoints(listOf(one.url("/"), two.url("/")))
    one.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
    two.enqueue(answer(1))
    val failure = runCatching { grpc(endpoints, one.url("/")).unary("machine.MachineService/Reboot", byteArrayOf()) }.exceptionOrNull()
    assertTrue("ended with $failure", failure is java.io.IOException)
    assertEquals(0, endpoints.current)
    assertEquals(0, two.requestCount)
  }

  @Test
  fun noneReachedIsToldAsTheFirst() = runTest {
    val other = ServerSocket(0).use { "http://127.0.0.1:${it.localPort}/".toHttpUrl() }
    val endpoints = TalosEndpoints(listOf(off, other))
    val failure = runCatching { grpc(endpoints, off).unary("machine.MachineService/Version", byteArrayOf()) }.exceptionOrNull()
    assertTrue("said ${failure?.message}", "${off.port}" in failure?.message.orEmpty())
    assertEquals(0, endpoints.current)
  }
}
