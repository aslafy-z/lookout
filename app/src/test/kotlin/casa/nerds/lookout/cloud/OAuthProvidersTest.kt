package casa.nerds.lookout.cloud

import casa.nerds.lookout.oidc.AuthRequest
import casa.nerds.lookout.oidc.DeviceGrant
import casa.nerds.lookout.oidc.DevicePoll
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Google's and Microsoft Entra ID's token endpoints, with answers shaped as their documentation shows them. */
class OAuthProvidersTest {
  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun take() = server.takeRequest(10, TimeUnit.SECONDS) ?: throw AssertionError("no request reached the server")

  private fun form(body: String?) = body.orEmpty().split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

  private val base
    get() = server.url("").toString().trimEnd('/')

  private val google
    get() = GoogleOAuth(OkHttpClient(), "https://accounts.google.com/o/oauth2/v2/auth", "$base/token")

  private val entra
    get() = EntraId(OkHttpClient()) { base }

  private val request = AuthRequest(state = "st", nonce = "no", verifier = "ve".repeat(22), redirectUri = "http://localhost:41234")

  @Test
  fun googleAsksForCloudPlatformOfflineWithPkce() {
    val url = google.authorizationUrl("123.apps.googleusercontent.com", request)
    val query = form(url.substringAfter('?'))
    assertTrue(url.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
    assertEquals("openid email https://www.googleapis.com/auth/cloud-platform", query["scope"])
    assertEquals("offline", query["access_type"])
    assertEquals("consent", query["prompt"])
    assertEquals("S256", query["code_challenge_method"])
    assertEquals("http://localhost:41234", query["redirect_uri"])
    assertFalse("ve".repeat(22) in url)
  }

  @Test
  fun googleTradesTheCodeThenRefreshes() {
    server.enqueue(MockResponse(body = """{"access_token":"ya29.a0","expires_in":3599,"refresh_token":"1//0g","scope":"openid https://www.googleapis.com/auth/cloud-platform","token_type":"Bearer","id_token":"x.y.z"}"""))
    assertEquals(OAuthTokens("ya29.a0", 1000 + 3599, "1//0g", "x.y.z"), google.exchange("cid", "csecret", "4/0Ab", request, 1000))
    val sent = form(take().body?.utf8())
    assertEquals(mapOf("grant_type" to "authorization_code", "code" to "4/0Ab", "redirect_uri" to "http://localhost:41234", "code_verifier" to "ve".repeat(22), "client_id" to "cid", "client_secret" to "csecret"), sent)

    // Google sends no new refresh token on a refresh: the one used stays.
    server.enqueue(MockResponse(body = """{"access_token":"ya29.a1","expires_in":3599,"scope":"https://www.googleapis.com/auth/cloud-platform","token_type":"Bearer"}"""))
    assertEquals(OAuthTokens("ya29.a1", 2000 + 3599, "1//0g", null), google.refresh("cid", "csecret", "1//0g", 2000))
    assertEquals("refresh_token", form(take().body?.utf8())["grant_type"])

    server.enqueue(MockResponse(code = 400, body = """{"error":"invalid_grant","error_description":"Token has been expired or revoked."}"""))
    val e = assertThrows(CredentialsRefused::class.java) { google.refresh("cid", "csecret", "1//0g", 2000) }
    assertTrue(e.message.contains("invalid_grant: Token has been expired or revoked."))
  }

  @Test
  fun entraAsksForADeviceCodeForTheClustersServerApp() {
    server.enqueue(
      MockResponse(
        body = """{"user_code":"F5QZ8JKLM","device_code":"DAQABAAEAAAD","verification_uri":"https://microsoft.com/devicelogin","expires_in":900,"interval":5,"message":"To sign in, use a web browser to open the page https://microsoft.com/devicelogin and enter the code F5QZ8JKLM to authenticate."}"""
      )
    )
    assertEquals(DeviceGrant("DAQABAAEAAAD", "F5QZ8JKLM", "https://microsoft.com/devicelogin", null, 900, 5), entra.deviceCode(AzureCloud.PUBLIC, "tenant-1", "80faf920-1908-4b52-b5ef-a8e7bedfc67a", "6dae42f8-4368-4678-94ff-3960e28e3630"))
    val request = take()
    assertEquals("/tenant-1/oauth2/v2.0/devicecode", request.target)
    assertEquals(
      mapOf("client_id" to "80faf920-1908-4b52-b5ef-a8e7bedfc67a", "scope" to "6dae42f8-4368-4678-94ff-3960e28e3630/.default offline_access openid profile"),
      form(request.body?.utf8()),
    )
  }

  @Test
  fun entraPollsUntilApprovedAndTakesItsOwnWordForDenied() {
    fun poll(code: Int, body: String): DevicePoll<OAuthTokens> {
      server.enqueue(MockResponse(code = code, body = body))
      return entra.poll(AzureCloud.PUBLIC, "tenant-1", "cid", "DAQABAAEAAAD", 1000)
    }
    assertEquals(DevicePoll.Pending, poll(400, """{"error":"authorization_pending","error_description":"AADSTS70016: OAuth 2.0 device flow error. Authorization is pending.","error_codes":[70016]}"""))
    assertEquals(DevicePoll.Denied, poll(400, """{"error":"authorization_declined","error_description":"AADSTS70000: the user declined"}"""))
    assertEquals(DevicePoll.Expired, poll(400, """{"error":"expired_token"}"""))
    assertEquals(DevicePoll.Unreachable, poll(503, "Service unavailable"))
    assertEquals(DevicePoll.Unreachable, poll(429, ""))
    assertEquals(
      DevicePoll.Granted(OAuthTokens("eyJ0eXAi", 1000 + 4436, "0.AUcA", "eyJhbGci")),
      poll(200, """{"token_type":"Bearer","scope":"6dae42f8-4368-4678-94ff-3960e28e3630/user.read","expires_in":4436,"ext_expires_in":4436,"access_token":"eyJ0eXAi","refresh_token":"0.AUcA","id_token":"eyJhbGci"}"""),
    )
    assertEquals("urn:ietf:params:oauth:grant-type:device_code", form(take().body?.utf8())["grant_type"])
  }

  @Test
  fun entraRefreshesWithTheRotatedTokenAndSignsInAServicePrincipal() {
    server.enqueue(MockResponse(body = """{"token_type":"Bearer","expires_in":3600,"access_token":"at2","refresh_token":"rt2"}"""))
    assertEquals(OAuthTokens("at2", 4600, "rt2", null), entra.refresh(AzureCloud.CHINA, "t", "cid", "srv", "rt1", 1000))
    assertEquals(mapOf("grant_type" to "refresh_token", "client_id" to "cid", "refresh_token" to "rt1", "scope" to "srv/.default offline_access openid profile"), form(take().body?.utf8()))

    server.enqueue(MockResponse(body = """{"token_type":"Bearer","expires_in":3599,"ext_expires_in":3599,"access_token":"app-token"}"""))
    assertEquals(OAuthTokens("app-token", 4599, null, null), entra.clientCredentials(AzureCloud.PUBLIC, "t", "app", "s3cret", "srv", 1000))
    assertEquals(mapOf("grant_type" to "client_credentials", "client_id" to "app", "client_secret" to "s3cret", "scope" to "srv/.default"), form(take().body?.utf8()))

    server.enqueue(MockResponse(code = 401, body = """{"error":"invalid_client","error_description":"AADSTS7000215: Invalid client secret provided.\r\nTrace ID: 1"}"""))
    val e = assertThrows(CredentialsRefused::class.java) { entra.clientCredentials(AzureCloud.PUBLIC, "t", "app", "wrong", "srv", 1000) }
    assertEquals(false, e.message.contains("Trace ID"))
  }

  @Test
  fun aServerErrorIsNotARefusal() {
    server.enqueue(MockResponse(code = 502, body = "bad gateway"))
    val e = assertThrows(IOException::class.java) { entra.refresh(AzureCloud.PUBLIC, "t", "cid", "srv", "rt", 1000) }
    assertFalse(e is CredentialsRefused)
    // A rate limit says nothing of the credentials, whatever words come with it.
    server.enqueue(MockResponse(code = 429, body = """{"error":"rate_limited","error_description":"Try again later"}"""))
    val limited = assertThrows(IOException::class.java) { entra.clientCredentials(AzureCloud.PUBLIC, "t", "app", "s", "srv", 1000) }
    assertFalse(limited is CredentialsRefused)
    // The page of a proxy on the way is not the endpoint's refusal; a 401 is, with no word on why.
    server.enqueue(MockResponse(code = 403, body = "<html>Blocked by the proxy</html>"))
    server.enqueue(MockResponse(code = 401, body = ""))
    val blocked = assertThrows(IOException::class.java) { entra.refresh(AzureCloud.PUBLIC, "t", "cid", "srv", "rt", 1000) }
    assertFalse(blocked is CredentialsRefused)
    assertThrows(CredentialsRefused::class.java) { entra.refresh(AzureCloud.PUBLIC, "t", "cid", "srv", "rt", 1000) }
  }

  @Test
  fun knowsTheCloudsOfAzure() {
    assertEquals(AzureCloud.PUBLIC, AzureCloud.of("AzurePublicCloud"))
    assertEquals(AzureCloud.CHINA, AzureCloud.of("AzureChinaCloud"))
    assertEquals(AzureCloud.US_GOVERNMENT, AzureCloud.of("AzureUSGovernmentCloud"))
    assertEquals(AzureCloud.PUBLIC, AzureCloud.of(null))
  }
}
