package casa.nerds.lookout.oidc

import casa.nerds.lookout.text.en
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SignInTest {
  private val server = MockWebServer()
  private var stored: OidcTokens? = null
  private val store =
    object : TokenStore {
      override fun read() = stored

      override fun write(tokens: OidcTokens?) {
        stored = tokens
      }
    }

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private val base
    get() = server.url("").toString().trimEnd('/')

  private fun freePort() = ServerSocket(0).use { it.localPort }

  private fun signIn(config: OidcConfig): SignIn {
    val issuer = OidcIssuer(config, OkHttpClient())
    return SignIn(OidcSession(config, issuer, store), issuer, "lookout-test:/back")
  }

  private fun discovery(device: Boolean) =
    MockResponse(
      body =
        """{"issuer":"$base","authorization_endpoint":"$base/auth","token_endpoint":"$base/token"""" +
          (if (device) ""","device_authorization_endpoint":"$base/device/code"""" else "") +
          "}"
    )

  private val deviceGrant = """{"device_code":"dev","user_code":"ABCD-EFGH","verification_uri":"https://id.example.com/device","expires_in":300,"interval":5}"""

  @Test
  fun deviceGrantShowsTheCodeThenPollsUntilApproved() = runTest {
    val idToken = jwt("""{"sub":"u1","email":"ada@example.com","exp":1796560000}""")
    server.enqueue(discovery(device = true))
    server.enqueue(MockResponse(body = deviceGrant))
    server.enqueue(MockResponse(code = 400, body = """{"error":"authorization_pending"}"""))
    server.enqueue(MockResponse(code = 400, body = """{"error":"slow_down"}"""))
    server.enqueue(MockResponse(body = """{"id_token":"$idToken","refresh_token":"r1"}"""))
    val states = signIn(OidcConfig(base, "cli")).run(SignInWay.AUTO).toList()
    assertEquals(SignInState.Starting, states[0])
    val device = states[1] as SignInState.Device
    assertEquals("ABCD-EFGH", device.userCode)
    assertEquals("https://id.example.com/device", device.openUri)
    assertEquals(SignInState.Done("ada@example.com"), states[2])
    assertEquals(OidcTokens(base, "cli", idToken, "r1"), stored)
    assertEquals(5, server.requestCount)
  }

  @Test
  fun deviceGrantEndsWhenRefusedOrExpired() = runTest {
    server.enqueue(discovery(device = true))
    server.enqueue(MockResponse(body = deviceGrant))
    server.enqueue(MockResponse(code = 400, body = """{"error":"access_denied"}"""))
    assertEquals("The sign-in was refused.", (signIn(OidcConfig(base, "cli")).run(SignInWay.AUTO).toList().last() as SignInState.Failed).message.en())

    server.enqueue(discovery(device = true))
    server.enqueue(MockResponse(body = deviceGrant))
    server.enqueue(MockResponse(code = 400, body = """{"error":"expired_token"}"""))
    assertEquals("The code expired before the sign-in was approved.", (signIn(OidcConfig(base, "cli")).run(SignInWay.AUTO).toList().last() as SignInState.Failed).message.en())
    assertNull(stored)
  }

  /** What a browser does with the address of [SignInState.Browser]: the issuer sends it to the redirect with a code. */
  private fun browse(url: String, code: String = "c1"): String {
    val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    val client = OkHttpClient.Builder().followRedirects(false).build()
    return client.newCall(Request.Builder().url("${query["redirect_uri"]}/?code=$code&state=${query["state"]}").build()).execute().use { response ->
      assertEquals(302, response.code)
      response.header("Location").orEmpty()
    }
  }

  private fun nonceOf(url: String) = url.substringAfter("nonce=").substringBefore('&')

  @Test
  fun redirectFlowWhenTheIssuerHasNoDeviceEndpoint() = runBlocking<Unit> {
    val config = OidcConfig(base, "cli", redirectPorts = listOf(freePort()))
    server.enqueue(discovery(device = false))
    val states = mutableListOf<SignInState>()
    signIn(config).run(SignInWay.AUTO).collect { state ->
      states += state
      if (state is SignInState.Browser) {
        assertTrue(state.url.startsWith("$base/auth?response_type=code&client_id=cli&redirect_uri=http%3A%2F%2Flocalhost%3A${config.redirectPorts[0]}"))
        val idToken = jwt("""{"sub":"u1","nonce":"${nonceOf(state.url)}","exp":1796560000}""")
        server.enqueue(MockResponse(body = """{"id_token":"$idToken"}"""))
        launch(Dispatchers.IO) { assertEquals("lookout-test:/back", browse(state.url)) }
      }
    }
    assertEquals(SignInState.Done("u1"), states.last())
    assertEquals(base, stored?.issuer)
  }

  @Test
  fun redirectFlowWhenTheDeviceRequestIsRefusedOrTheKubeconfigAsksForIt() = runBlocking<Unit> {
    server.enqueue(discovery(device = true))
    server.enqueue(MockResponse(code = 400, body = """{"error":"unauthorized_client"}"""))
    val refused = signIn(OidcConfig(base, "cli", redirectPorts = listOf(freePort()))).run(SignInWay.AUTO)
    assertTrue(withContext(Dispatchers.IO) { refused.first { it !is SignInState.Starting } } is SignInState.Browser)
    assertEquals(2, server.requestCount)

    server.enqueue(discovery(device = true))
    val asked = signIn(OidcConfig(base, "cli", grant = GrantChoice.AUTHCODE, redirectPorts = listOf(freePort()))).run(SignInWay.AUTO)
    assertTrue(asked.first { it !is SignInState.Starting } is SignInState.Browser)
    // No device request went out.
    assertEquals(3, server.requestCount)
  }

  @Test
  fun anIdTokenOfAnotherRequestIsRefused() = runBlocking<Unit> {
    server.enqueue(discovery(device = false))
    val states = mutableListOf<SignInState>()
    signIn(OidcConfig(base, "cli", redirectPorts = listOf(freePort()))).run(SignInWay.REDIRECT).collect { state ->
      states += state
      if (state is SignInState.Browser) {
        server.enqueue(MockResponse(body = """{"id_token":"${jwt("""{"sub":"u1","nonce":"another"}""")}"}"""))
        launch(Dispatchers.IO) { browse(state.url) }
      }
    }
    assertTrue(states.last() is SignInState.Failed)
    assertNull(stored)
  }

  @Test
  fun anIssuerThatCannotBeReachedFailsTheSignIn() = runTest {
    server.enqueue(MockResponse(code = 500, body = "down"))
    assertTrue(signIn(OidcConfig(base, "cli")).run(SignInWay.AUTO).toList().last() is SignInState.Failed)
  }
}
