package casa.nerds.lookout.kube

import casa.nerds.lookout.talos.Grpc
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A connection kept from an earlier call breaks once the change is out: the cluster may have it, so it is not sent again. */
class SentOnceTest {

  // Real sockets: what OkHttp sends again is decided under its interceptors, where a test's own server does not reach.
  private val server = MockWebServer().apply { start() }
  private val url = server.url("/").toString().trimEnd('/')
  private val http = OkHttpClient()

  @After fun stop() = server.close()

  private suspend fun sentOnce(kept: MockResponse, first: suspend () -> Unit, change: suspend () -> Unit) {
    server.enqueue(kept)
    first()
    val before = server.requestCount
    server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
    server.enqueue(MockResponse(body = "{}"))
    val failure = runCatching { change() }.exceptionOrNull()
    assertTrue("ended with $failure", failure is java.io.IOException)
    assertEquals(1, server.requestCount - before)
  }

  private suspend fun read() = KubeWrites(url, http).toService(Sent("GET", "/healthz", null))

  @Test
  fun aChangeToAService() = runTest { sentOnce(MockResponse(body = "ok"), { read() }) { KubeWrites(url, http).toService(Sent("POST", "/api/v2/silences", "{}")) } }

  @Test
  fun aDeletionWithoutABody() = runTest { sentOnce(MockResponse(body = "ok"), { read() }) { KubeWrites(url, http).toService(Sent("DELETE", "/api/v2/silence/a", null)) } }

  @Test
  fun aChangeToAnObject() = runTest {
    sentOnce(MockResponse(body = "ok"), { read() }) { KubeWrites(url, http).apply(WriteAction.Restart("StatefulSet", "db", "pg"), dryRun = false) }
  }

  @Test
  fun aChangeToAMachine() = runTest {
    sentOnce(MockResponse(body = "ok"), { read() }) { Grpc(url, http).unary("machine.MachineService/Reboot", byteArrayOf(), once = true) }
  }

  @Test
  fun aReadIsAskedAgain() = runTest {
    server.enqueue(MockResponse(body = "ok"))
    read()
    server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
    server.enqueue(MockResponse(body = "ok"))
    read()
    assertEquals(3, server.requestCount)
  }
}
