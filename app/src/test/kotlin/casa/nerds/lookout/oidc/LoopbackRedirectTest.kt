package casa.nerds.lookout.oidc

import casa.nerds.lookout.text.raw
import java.io.IOException
import java.net.ServerSocket
import kotlinx.coroutines.CancellationException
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

  private fun freePort() = ServerSocket(0).use { it.localPort }

  private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.header("Location") }

  @Test
  fun takesTheFirstFreePortOnLoopback() {
    val taken = ServerSocket(0)
    val free = freePort()
    LoopbackRedirect.open(listOf(taken.localPort, free), "app:/back").use { assertEquals("http://localhost:$free", it.uri) }
    assertThrows(IOException::class.java) { LoopbackRedirect.open(listOf(taken.localPort), "app:/back") }
    taken.close()
  }

  @Test
  fun answersOnlyTheRedirectItWaitsFor() = runBlocking<Unit> {
    LoopbackRedirect.open(listOf(freePort()), "app:/back").use { loopback ->
      val answer = async(Dispatchers.IO) { loopback.await(request) }
      assertEquals(404 to null, get(loopback.uri + "/favicon.ico"))
      assertEquals(404 to null, get(loopback.uri + "/"))
      assertEquals(400 to null, get(loopback.uri + "/?code=stolen&state=other"))
      assertEquals(302 to "app:/back", get(loopback.uri + "/?code=c1&state=st"))
      assertEquals(AuthAnswer.Code("c1"), answer.await())
    }
  }

  @Test
  fun passesOnARefusalOfTheIssuer() = runBlocking<Unit> {
    LoopbackRedirect.open(listOf(freePort()), "app:/back").use { loopback ->
      val answer = async(Dispatchers.IO) { loopback.await(request) }
      assertEquals(302, get(loopback.uri + "/?error=access_denied&state=st").first)
      assertEquals(AuthAnswer.Refused(raw("access_denied")), answer.await())
    }
  }

  @Test
  fun stopsListeningWhenTheWaitIsCancelled() = runBlocking<Unit> {
    val loopback = LoopbackRedirect.open(listOf(freePort()), "app:/back")
    val answer = async(Dispatchers.IO) { loopback.await(request) }
    answer.cancelAndJoin()
    assertTrue(answer.getCompletionExceptionOrNull() is CancellationException)
    assertThrows(IOException::class.java) { get(loopback.uri + "/?code=c1&state=st") }
  }
}
