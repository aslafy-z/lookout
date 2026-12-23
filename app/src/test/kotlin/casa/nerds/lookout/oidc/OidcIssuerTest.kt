package casa.nerds.lookout.oidc

import java.util.Base64
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OidcIssuerTest {
  private val server = MockWebServer()

  /** The next request the server got; a call that sent none fails the test instead of hanging it. */
  private fun take() = server.takeRequest(10, TimeUnit.SECONDS) ?: throw AssertionError("no request reached the server")

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private val base
    get() = server.url("").toString().trimEnd('/')

  private fun config(secret: String? = null) = OidcConfig(base, "cli", secret, extraScopes = listOf("email"))

  private fun issuer(secret: String? = null) = OidcIssuer(config(secret), OkHttpClient())

  private fun discovery(device: Boolean = true, methods: String = "") =
    MockResponse(
      body =
        """{"issuer":"$base","authorization_endpoint":"$base/auth","token_endpoint":"$base/token",""" +
          (if (device) """"device_authorization_endpoint":"$base/device/code",""" else "") +
          """"token_endpoint_auth_methods_supported":[$methods],"jwks_uri":"$base/keys"}"""
    )

  private val idToken = jwt("""{"sub":"u1","exp":1796560000}""")

  @Test
  fun aDiscoveryPageThatFailsRefusesNoRefreshToken() {
    // A new process has not read the discovery yet, and the issuer restarts behind its ingress.
    val issuer = issuer()
    server.enqueue(MockResponse(code = 502, body = "bad gateway"))
    assertTrue(issuer.refresh("r1") is RefreshReply.Unreachable)
    server.enqueue(MockResponse(body = "<html>starting</html>"))
    assertTrue(issuer.refresh("r1") is RefreshReply.Unreachable)
    // Back up, the same token renews.
    server.enqueue(discovery())
    server.enqueue(MockResponse(body = """{"id_token":"$idToken"}"""))
    assertEquals(RefreshReply.Refreshed(TokenReply(idToken, null)), issuer.refresh("r1"))
  }

  @Test
  fun readsTheDiscoveryDocumentOnce() {
    server.enqueue(discovery())
    val issuer = issuer()
    assertEquals("$base/device/code", issuer.discovery().deviceAuthorizationEndpoint)
    assertEquals("$base/token", issuer.discovery().tokenEndpoint)
    assertEquals(1, server.requestCount)
    assertEquals("/.well-known/openid-configuration", take().target)
  }

  @Test
  fun refusesADocumentOfAnotherIssuer() {
    server.enqueue(MockResponse(body = """{"issuer":"https://evil.example.com","authorization_endpoint":"x","token_endpoint":"y"}"""))
    assertThrows(OidcException::class.java) { issuer().discovery() }
    server.enqueue(MockResponse(code = 404, body = "nope"))
    assertThrows(OidcException::class.java) { issuer().discovery() }
  }

  @Test
  fun asksForADeviceCode() {
    server.enqueue(discovery())
    server.enqueue(
      MockResponse(
        body =
          """{"device_code":"dc-1","user_code":"ABCD-EFGH","verification_uri":"$base/device","verification_uri_complete":"$base/device?user_code=ABCD-EFGH","expires_in":300,"interval":5}"""
      )
    )
    val grant = issuer().deviceAuthorize()
    assertEquals(DeviceGrant("dc-1", "ABCD-EFGH", "$base/device", "$base/device?user_code=ABCD-EFGH", 300, 5), grant)
    take()
    val request = take()
    assertEquals("/device/code", request.target)
    assertEquals("client_id=cli&scope=openid+email", request.body?.utf8())
    assertFalse("dc-1" in grant.toString())
  }

  @Test
  fun aRefusedDeviceRequestTellsTheError() {
    server.enqueue(discovery())
    server.enqueue(MockResponse(code = 400, body = """{"error":"unauthorized_client","error_description":"Device flow is off for this client"}"""))
    val e = assertThrows(OidcException::class.java) { issuer().deviceAuthorize() }
    assertEquals("unauthorized_client", e.error)
    assertTrue("Device flow is off" in e.message.orEmpty())
  }

  @Test
  fun readsEveryAnswerOfADevicePoll() {
    server.enqueue(discovery())
    val issuer = issuer()
    fun poll(code: Int, body: String): DevicePoll<TokenReply> {
      server.enqueue(MockResponse(code = code, body = body))
      return issuer.pollDevice("dev")
    }
    assertEquals(DevicePoll.Pending, poll(400, """{"error":"authorization_pending"}"""))
    assertEquals(DevicePoll.SlowDown, poll(400, """{"error":"slow_down"}"""))
    assertEquals(DevicePoll.Expired, poll(400, """{"error":"expired_token"}"""))
    assertEquals(DevicePoll.Denied, poll(400, """{"error":"access_denied"}"""))
    assertTrue(poll(401, """{"error":"invalid_client"}""") is DevicePoll.Failed)
    assertTrue(poll(502, "<html>bad gateway</html>") is DevicePoll.Failed)
    // An answer without an ID token is of no use to the API server.
    assertTrue(poll(200, """{"access_token":"at","token_type":"bearer"}""") is DevicePoll.Failed)
    assertEquals(DevicePoll.Granted(TokenReply(idToken, "r1")), poll(200, """{"access_token":"at","id_token":"$idToken","refresh_token":"r1"}"""))
    take()
    assertEquals("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code&device_code=dev&client_id=cli", take().body?.utf8())
  }

  @Test
  fun aPollThatGetsNoAnswerIsNotAVerdict() {
    server.enqueue(discovery())
    val issuer = issuer()
    issuer.discovery()
    server.close()
    assertEquals(DevicePoll.Unreachable, issuer.pollDevice("dev"))
  }

  @Test
  fun tradesTheCodeWithItsVerifier() {
    server.enqueue(discovery())
    server.enqueue(MockResponse(body = """{"id_token":"$idToken"}"""))
    val request = AuthRequest("st", "no", "ver", "http://localhost:8000")
    assertEquals(TokenReply(idToken, null), issuer().exchange("c1", request))
    take()
    val sent = take()
    assertEquals("grant_type=authorization_code&code=c1&redirect_uri=http%3A%2F%2Flocalhost%3A8000&code_verifier=ver&client_id=cli", sent.body?.utf8())
    assertNull(sent.headers["Authorization"])
  }

  @Test
  fun aRefusedCodeTellsWhy() {
    server.enqueue(discovery())
    server.enqueue(MockResponse(code = 400, body = """{"error":"invalid_grant","error_description":"Invalid or expired code"}"""))
    val e = assertThrows(OidcException::class.java) { issuer().exchange("c1", AuthRequest("st", "no", "ver", "http://localhost:8000")) }
    assertTrue("invalid_grant: Invalid or expired code" in e.message.orEmpty())
  }

  @Test
  fun sendsTheSecretAsBasicUnlessTheIssuerOnlyTakesTheForm() {
    server.enqueue(discovery())
    server.enqueue(MockResponse(body = """{"id_token":"$idToken"}"""))
    issuer("s e/cret").refresh("r1")
    take()
    val basic = take()
    assertEquals("Basic " + Base64.getEncoder().encodeToString("cli:s+e%2Fcret".toByteArray()), basic.headers["Authorization"])
    assertEquals("grant_type=refresh_token&refresh_token=r1&client_id=cli", basic.body?.utf8())

    server.enqueue(discovery(methods = """"client_secret_post""""))
    server.enqueue(MockResponse(body = """{"id_token":"$idToken"}"""))
    issuer("s3cret").refresh("r1")
    take()
    val form = take()
    assertNull(form.headers["Authorization"])
    assertEquals("grant_type=refresh_token&refresh_token=r1&client_id=cli&client_secret=s3cret", form.body?.utf8())
  }

  @Test
  fun tellsARefusedRefreshFromAnIssuerThatIsDown() {
    server.enqueue(discovery())
    val issuer = issuer()
    server.enqueue(MockResponse(body = """{"id_token":"$idToken","refresh_token":"r2"}"""))
    assertEquals(RefreshReply.Refreshed(TokenReply(idToken, "r2")), issuer.refresh("r1"))
    server.enqueue(MockResponse(code = 400, body = """{"error":"invalid_grant","error_description":"Refresh token expired"}"""))
    val refused = issuer.refresh("r2") as RefreshReply.Refused
    assertTrue("Refresh token expired" in refused.reason)
    server.enqueue(MockResponse(body = """{"access_token":"a1"}"""))
    assertTrue(issuer.refresh("r2") is RefreshReply.Refused)
    // What says nothing of the refresh token: a server error, a rate limit, the page of a proxy, an issuer that asks to wait.
    val passing =
      listOf(
        MockResponse(code = 503, body = "down"),
        MockResponse(code = 429, body = """{"error":"invalid_grant"}"""),
        MockResponse(code = 404, body = "<html>default backend</html>"),
        MockResponse(code = 400, body = """{"error":"temporarily_unavailable"}"""),
        MockResponse(code = 404, body = """{"error":"not found"}"""),
        MockResponse(body = "<html>Back soon</html>"),
        MockResponse(body = """{"status":"maintenance"}"""),
      )
    for (answer in passing) {
      server.enqueue(answer)
      assertTrue(answer.toString(), issuer.refresh("r2") is RefreshReply.Unreachable)
    }
    server.close()
    assertTrue(issuer.refresh("r2") is RefreshReply.Unreachable)
  }
}
