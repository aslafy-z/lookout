package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.cloud.CredentialsRefused
import casa.nerds.lookout.oidc.DeviceGrant
import casa.nerds.lookout.oidc.DevicePoll
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** IAM Identity Center answers shaped as the SSO OIDC and SSO portal API references show them. */
class AwsSsoTest {
  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun take() = server.takeRequest(10, TimeUnit.SECONDS) ?: throw AssertionError("no request reached the server")

  private val base
    get() = server.url("").toString().trimEnd('/')

  private val sso
    get() = AwsSso(OkHttpClient(), { "$base/oidc/$it" }, { "$base/portal/$it" })

  private val client = SsoClient("client-id", "client-secret", 1_900_000_000)

  @Test
  fun registersAPublicClientForAccountAccess() {
    server.enqueue(MockResponse(body = """{"clientId":"client-id","clientIdIssuedAt":1796637600,"clientSecret":"client-secret","clientSecretExpiresAt":1804413600}"""))
    assertEquals(SsoClient("client-id", "client-secret", 1804413600), sso.register("eu-west-1", 1796637600))
    val request = take()
    assertEquals("/oidc/eu-west-1/client/register", request.target)
    assertEquals("""{"clientName":"Lookout","clientType":"public","scopes":["sso:account:access"]}""", request.body?.utf8())
  }

  @Test
  fun startsTheDeviceAuthorization() {
    server.enqueue(
      MockResponse(
        body = """{"deviceCode":"dc","expiresIn":600,"interval":1,"userCode":"ABCD-EFGH","verificationUri":"https://device.sso.eu-west-1.amazonaws.com/","verificationUriComplete":"https://device.sso.eu-west-1.amazonaws.com/?user_code=ABCD-EFGH"}"""
      )
    )
    assertEquals(
      DeviceGrant("dc", "ABCD-EFGH", "https://device.sso.eu-west-1.amazonaws.com/", "https://device.sso.eu-west-1.amazonaws.com/?user_code=ABCD-EFGH", 600, 1),
      sso.authorize("eu-west-1", client, "https://example.awsapps.com/start"),
    )
    assertEquals("""{"clientId":"client-id","clientSecret":"client-secret","startUrl":"https://example.awsapps.com/start"}""", take().body?.utf8())
  }

  @Test
  fun readsEveryAnswerOfAPoll() {
    fun poll(code: Int, body: String): DevicePoll<SsoToken> {
      server.enqueue(MockResponse(code = code, body = body))
      return sso.poll("eu-west-1", client, "dc", 1000)
    }
    assertEquals(DevicePoll.Pending, poll(400, """{"error":"authorization_pending","error_description":null}"""))
    assertEquals(DevicePoll.SlowDown, poll(400, """{"error":"slow_down"}"""))
    assertEquals(DevicePoll.Expired, poll(400, """{"error":"expired_token"}"""))
    assertEquals(DevicePoll.Denied, poll(400, """{"error":"access_denied"}"""))
    assertEquals(DevicePoll.Unreachable, poll(500, """{"error":"server_error"}"""))
    assertEquals(DevicePoll.Granted(SsoToken("at", 1000 + 28800, "rt")), poll(200, """{"accessToken":"at","tokenType":"Bearer","expiresIn":28800,"refreshToken":"rt"}"""))
    assertTrue(poll(400, """{"error":"invalid_client","error_description":"client expired"}""") is DevicePoll.Failed)
    repeat(6) { take() }
  }

  @Test
  fun refreshesAndKeepsTheRefreshTokenWhenNoneComesBack() {
    server.enqueue(MockResponse(body = """{"accessToken":"at2","tokenType":"Bearer","expiresIn":3600}"""))
    assertEquals(SsoToken("at2", 4600, "rt"), sso.refresh("eu-west-1", client, "rt", 1000))
    assertEquals("""{"clientId":"client-id","clientSecret":"client-secret","grantType":"refresh_token","refreshToken":"rt"}""", take().body?.utf8())
    server.enqueue(MockResponse(code = 400, body = """{"error":"invalid_grant","error_description":"Invalid refresh token provided"}"""))
    assertThrows(CredentialsRefused::class.java) { sso.refresh("eu-west-1", client, "rt", 1000) }
  }

  @Test
  fun getsTheCredentialsOfARole() {
    server.enqueue(
      MockResponse(
        body = """{"roleCredentials":{"accessKeyId":"ASIAEXAMPLE","secretAccessKey":"secret","sessionToken":"session","expiration":1796641200000}}"""
      )
    )
    assertEquals(Expiring(AwsCredentials("ASIAEXAMPLE", "secret", "session"), 1796641200), sso.roleCredentials("eu-west-1", "at", "111122223333", "ReadOnly"))
    val request = take()
    assertEquals("/portal/eu-west-1/federation/credentials?role_name=ReadOnly&account_id=111122223333", request.target)
    assertEquals("at", request.headers["x-amz-sso_bearer_token"])
    server.enqueue(MockResponse(code = 401, body = """{"message":"Session token not found or invalid"}"""))
    assertThrows(CredentialsRefused::class.java) { sso.roleCredentials("eu-west-1", "at", "111122223333", "ReadOnly") }
  }
}
