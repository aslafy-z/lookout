package casa.nerds.lookout.oidc

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.net.InetAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInTest {
  private val server = FakeServer("http://issuer.test")
  private var stored: OidcTokens? = null
  private val store =
    object : TokenStore {
      override fun read() = stored

      override fun write(tokens: OidcTokens?) {
        stored = tokens
      }
    }

  private val base
    get() = server.url("").toString().trimEnd('/')

  /** Port 0: the listener binds a port the system picks, so no other process can take it between a pick and the bind. */
  private val anyPort = listOf(0)

  private fun signIn(config: OidcConfig): SignIn {
    val issuer = OidcIssuer(config, server.client)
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

  /**
   * What a browser does with the address of [SignInState.Browser]: the issuer sends it to the
   * redirect with a code, on the loopback address the listener binds. The request is written the
   * moment the socket connects, so the listener's own read timeout never runs out; the answer is
   * awaited for a minute, a bound for a listener that hangs rather than for a slow machine.
   */
  private fun browse(url: String, code: String = "c1"): String {
    val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    val port = query["redirect_uri"]!!.substringAfterLast(':').toInt()
    Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
      socket.soTimeout = 60_000
      socket.getOutputStream().apply {
        write("GET /?code=$code&state=${java.net.URLEncoder.encode(query["state"], "UTF-8")} HTTP/1.1\r\nHost: localhost:$port\r\n\r\n".toByteArray())
        flush()
      }
      val head = socket.getInputStream().bufferedReader().lineSequence().takeWhile { it.isNotEmpty() }.toList()
      assertEquals("HTTP/1.1 302 Found", head.first())
      return head.firstOrNull { it.startsWith("Location: ") }?.removePrefix("Location: ").orEmpty()
    }
  }

  private fun nonceOf(url: String) = url.substringAfter("nonce=").substringBefore('&')

  @Test
  fun redirectFlowWhenTheIssuerHasNoDeviceEndpoint() = runBlocking<Unit> {
    val config = OidcConfig(base, "cli", redirectPorts = anyPort)
    server.enqueue(discovery(device = false))
    val states = mutableListOf<SignInState>()
    signIn(config).run(SignInWay.AUTO).collect { state ->
      states += state
      if (state is SignInState.Browser) {
        assertTrue(Regex("""\Q$base\E/auth\?response_type=code&client_id=cli&redirect_uri=http%3A%2F%2Flocalhost%3A[1-9]\d*&.*""").matches(state.url))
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
    val refused = signIn(OidcConfig(base, "cli", redirectPorts = anyPort)).run(SignInWay.AUTO)
    assertTrue(withContext(Dispatchers.IO) { refused.first { it !is SignInState.Starting } } is SignInState.Browser)
    assertEquals(2, server.requestCount)

    server.enqueue(discovery(device = true))
    val asked = signIn(OidcConfig(base, "cli", grant = GrantChoice.AUTHCODE, redirectPorts = anyPort)).run(SignInWay.AUTO)
    assertTrue(asked.first { it !is SignInState.Starting } is SignInState.Browser)
    // No device request went out.
    assertEquals(3, server.requestCount)
  }

  @Test
  fun anIdTokenOfAnotherRequestIsRefused() = runBlocking<Unit> {
    server.enqueue(discovery(device = false))
    val states = mutableListOf<SignInState>()
    signIn(OidcConfig(base, "cli", redirectPorts = anyPort)).run(SignInWay.REDIRECT).collect { state ->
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
