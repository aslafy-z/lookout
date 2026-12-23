package casa.nerds.lookout.talos

import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSink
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

  /** A stream of two messages on the first endpoint, which stops taking connections between them: what the stream gave, or how it ended. */
  private suspend fun openThroughAMove(reopens: Boolean): Result<List<Int>> = coroutineScope {
    val unreachable = AtomicBoolean()
    val sockets =
      object : SocketFactory() {
        override fun createSocket(): Socket =
          object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) = if (unreachable.get() && (endpoint as InetSocketAddress).port == one.port) throw ConnectException() else super.connect(endpoint, timeout)
          }

        override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()

        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) = throw UnsupportedOperationException()

        override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()

        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) = throw UnsupportedOperationException()
      }
    val moved = CountDownLatch(1)
    val message = Grpc.frame(byteArrayOf(1))
    val body =
      object : MockResponseBody {
        override val contentLength = 2L * message.size

        override fun writeTo(sink: BufferedSink) {
          sink.write(message)
          sink.flush()
          moved.await(10, TimeUnit.SECONDS)
          sink.write(message)
        }
      }
    one.enqueue(MockResponse.Builder().addHeader("grpc-status", "0").body(body).build())
    two.enqueue(answer(2))
    val endpoints = TalosEndpoints(listOf(one.url("/"), two.url("/")))
    val grpc = Grpc(one.url("/").toString().trimEnd('/'), endpoints.on(OkHttpClient.Builder().socketFactory(sockets).build()))
    val first = CompletableDeferred<Unit>()
    val stream = async(Dispatchers.IO) { runCatching { grpc.follow("machine.MachineService/EtcdSnapshot", byteArrayOf(), reopens = reopens).onEach { first.complete(Unit) }.map { it[0].toInt() }.toList() } }
    first.await()
    unreachable.set(true)
    assertArrayEquals(byteArrayOf(2), grpc.unary("machine.MachineService/Version", byteArrayOf()))
    assertEquals(1, endpoints.current)
    // A message that comes while the connection is being cut can still be read: the one that ends
    // the stream waits until it is cut, or until the server has waited long enough.
    if (!reopens) moved.countDown()
    stream.await().also { moved.countDown() }
  }

  @Test
  fun aSnapshotGoesOnThroughAMoveToAnotherEndpoint() = runTest { assertEquals(listOf(1, 1), openThroughAMove(reopens = false).getOrThrow()) }

  @Test
  fun aFollowedLogEndsToBeOpenedAgainOnTheOther() = runTest {
    val stream = openThroughAMove(reopens = true)
    assertTrue("ended with $stream", stream.exceptionOrNull() is IOException)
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
