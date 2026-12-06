package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.oidc.OidcBearer
import casa.nerds.lookout.oidc.OidcConfig
import casa.nerds.lookout.oidc.SignInRequired
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class KubeTlsOidcTest {
  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun context() =
    ResolvedContext("people", server.url("").toString().trimEnd('/'), caPem = null, insecureSkipTlsVerify = false, namespace = null, auth = Auth.Oidc(OidcConfig("https://id.example.com", "cli")))

  private fun get(bearer: OidcBearer) = KubeTls.client(context(), oidc = bearer).newCall(Request.Builder().url(server.url("/version")).build()).execute().use { it.code }

  @Test
  fun sendsTheIdTokenAsBearer() {
    server.enqueue(MockResponse(body = "{}"))
    assertEquals(200, get { "id-1" })
    assertEquals("Bearer id-1", server.takeRequest().headers["Authorization"])
  }

  @Test
  fun answersA401OnceWithAnotherToken() {
    server.enqueue(MockResponse(code = 401))
    server.enqueue(MockResponse(body = "{}"))
    val rejected = mutableListOf<String?>()
    assertEquals(
      200,
      get { was ->
        rejected += was
        if (was == null) "id-1" else "id-2"
      },
    )
    assertEquals(listOf(null, "id-1"), rejected)
    assertEquals("Bearer id-1", server.takeRequest().headers["Authorization"])
    assertEquals("Bearer id-2", server.takeRequest().headers["Authorization"])
  }

  @Test
  fun a401ToAFreshTokenIsTheAnswer() {
    server.enqueue(MockResponse(code = 401))
    assertEquals(401, get { "id-1" })
    assertEquals(1, server.requestCount)
    server.enqueue(MockResponse(code = 401))
    server.enqueue(MockResponse(code = 401))
    assertEquals(401, get { was -> if (was == null) "id-1" else "id-2" })
    assertEquals(3, server.requestCount)
  }

  @Test
  fun aSessionThatEndedFailsTheRequest() {
    assertThrows(SignInRequired::class.java) { get { throw SignInRequired(raw("Sign in again")) } }
    server.enqueue(MockResponse(code = 401))
    assertThrows(SignInRequired::class.java) { get { was -> if (was == null) "id-1" else throw SignInRequired(raw("Sign in again")) } }
  }
}
