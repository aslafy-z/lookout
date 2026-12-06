package casa.nerds.lookout.oidc

import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthCodeTest {
  private val config = OidcConfig("https://id.example.com", "look out", extraScopes = listOf("email", "offline_access"))
  private val request = AuthRequest(state = "st", nonce = "no", verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", redirectUri = "http://localhost:8000")

  @Test
  fun challengeIsTheOneOfRfc7636() {
    assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", AuthCode.challenge(request.verifier))
  }

  @Test
  fun buildsTheAuthorizationAddress() {
    assertEquals(
      "https://id.example.com/auth?response_type=code&client_id=look+out&redirect_uri=http%3A%2F%2Flocalhost%3A8000" +
        "&scope=openid+email+offline_access&state=st&nonce=no&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256",
      request.url("https://id.example.com/auth", config),
    )
    assertTrue(request.url("https://id.example.com/auth?tenant=a", config).startsWith("https://id.example.com/auth?tenant=a&response_type=code"))
  }

  @Test
  fun everyRequestHasItsOwnSecrets() {
    val a = AuthCode.request("http://localhost:8000")
    val b = AuthCode.request("http://localhost:8000")
    assertNotEquals(a.state, b.state)
    assertNotEquals(a.verifier, b.verifier)
    assertEquals(43, a.verifier.length)
    assertTrue("redacted" in a.toString() && a.verifier !in a.toString())
  }

  @Test
  fun readsTheAnswerOfTheRedirect() {
    assertEquals(AuthAnswer.Code("c/1"), AuthCode.answer("code=c%2F1&state=st", request))
    assertEquals(AuthAnswer.Refused(raw("access_denied: The user said no")), AuthCode.answer("error=access_denied&error_description=The+user+said+no&state=st", request))
    assertTrue(AuthCode.answer("code=c&state=other", request) is AuthAnswer.Refused)
    assertTrue(AuthCode.answer("state=st", request) is AuthAnswer.Refused)
  }
}
