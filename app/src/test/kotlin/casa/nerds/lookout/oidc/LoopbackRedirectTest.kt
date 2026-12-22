package casa.nerds.lookout.oidc

import casa.nerds.lookout.text.raw
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopbackRedirectTest {
  private val http = OkHttpClient.Builder().followRedirects(false).build()
  private val request = AuthRequest("st", "no", "ver", "unused")

  /** Port 0: the listener binds a port the system picks, so no other process can take it between a pick and the bind. */
  private val anyPort = listOf(0)

  private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.header("Location") }

  /** The status of a visit to [target] written as it is: OkHttp would mend a broken escape. */
  private fun visit(uri: String, target: String): Int =
    Socket(InetAddress.getByName("127.0.0.1"), uri.substringAfterLast(':').toInt()).use { s ->
      s.getOutputStream().write("GET $target HTTP/1.1\r\n\r\n".toByteArray())
      s.getInputStream().bufferedReader().readLine().split(' ')[1].toInt()
    }

  private fun refused(uri: String): Boolean =
    try {
      Socket(InetAddress.getByName("127.0.0.1"), uri.substringAfterLast(':').toInt()).close()
      false
    } catch (_: ConnectException) {
      true
    }

  @Test
  fun skipsATakenPortOnLoopback() {
    ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { taken ->
      LoopbackRedirect.open(listOf(taken.localPort, 0), "app:/back").use { assertTrue(it.uri.substringAfterLast(':').toInt() !in setOf(0, taken.localPort)) }
      assertThrows(IOException::class.java) { LoopbackRedirect.open(listOf(taken.localPort), "app:/back") }
    }
  }

  @Test
  fun answersOnlyTheRedirectItWaitsFor() = runBlocking<Unit> {
    LoopbackRedirect.open(anyPort, "app:/back").use { loopback ->
      val answer = async(Dispatchers.IO) { loopback.await(request) }
      assertEquals(404 to null, get(loopback.uri + "/favicon.ico"))
      assertEquals(404 to null, get(loopback.uri + "/"))
      assertEquals(400 to null, get(loopback.uri + "/?code=stolen&state=other"))
      assertEquals(400, visit(loopback.uri, "/?a=%zz&state=st"))
      assertEquals(302 to "app:/back", get(loopback.uri + "/?code=c1&state=st"))
      assertEquals(AuthAnswer.Code("c1"), answer.await())
    }
  }

  @Test
  fun passesOnARefusalOfTheIssuer() = runBlocking<Unit> {
    LoopbackRedirect.open(anyPort, "app:/back").use { loopback ->
      val answer = async(Dispatchers.IO) { loopback.await(request) }
      assertEquals(302, get(loopback.uri + "/?error=access_denied&state=st").first)
      assertEquals(AuthAnswer.Refused(raw("access_denied")), answer.await())
    }
  }

  @Test
  fun stopsListeningWhenTheWaitIsCancelled() = runBlocking<Unit> {
    LoopbackRedirect.open(anyPort, "app:/back").use { loopback ->
      // Started at once, so the wait is under way, its close registered, when it is cancelled.
      val answer = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) { loopback.await(request) }
      answer.cancelAndJoin()
      assertTrue(answer.isCancelled)
      // Nothing listens any more: a connection is refused, not accepted and left unanswered. The
      // system may keep the listener until the thread blocked on it has returned.
      val until = System.currentTimeMillis() + 5_000
      while (!refused(loopback.uri)) {
        assertTrue("still accepted after 5 s", System.currentTimeMillis() < until)
        Thread.sleep(10)
      }
    }
  }
}
