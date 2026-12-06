package casa.nerds.lookout.oidc

import casa.nerds.lookout.text.en
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OidcSessionTest {
  private val config = OidcConfig("https://id.example.com", "cli")
  private var now = 10_000L
  private var stored: OidcTokens? = null
  private val asked = mutableListOf<String>()
  private var reply: (String) -> RefreshReply = { RefreshReply.Refused("unexpected") }

  private val store =
    object : TokenStore {
      override fun read() = stored

      override fun write(tokens: OidcTokens?) {
        stored = tokens
      }
    }

  private fun session() =
    OidcSession(
      config,
      {
        asked += it
        reply(it)
      },
      store,
    ) {
      now
    }

  private fun id(exp: Long, who: String = "ada@example.com") = jwt("""{"sub":"u1","email":"$who","exp":$exp}""")

  @Test
  fun signedOutUntilASignIn() {
    val s = session()
    assertThrows(SignInRequired::class.java) { s.token(null) }
    assertEquals(OidcStatus.SignedOut, s.status.value)
    s.signedIn(TokenReply(id(now + 3600), "r1"))
    assertEquals(OidcStatus.SignedIn("ada@example.com", now + 3600, renews = true), s.status.value)
    assertEquals(id(now + 3600), s.token(null))
    assertEquals(OidcTokens(config.issuer, config.clientId, id(now + 3600), "r1"), stored)
    assertTrue(asked.isEmpty())
  }

  @Test
  fun readsTheStoredTokensOfItsIssuerOnly() {
    stored = OidcTokens(config.issuer, config.clientId, id(now + 3600), "r1")
    assertEquals(id(now + 3600), session().token(null))
    stored = OidcTokens("https://other.example.com", config.clientId, id(now + 3600), "r1")
    assertThrows(SignInRequired::class.java) { session().token(null) }
  }

  @Test
  fun renewsBeforeExpiryAndKeepsARotatedRefreshToken() {
    stored = OidcTokens(config.issuer, config.clientId, id(now + 30), "r1")
    reply = { RefreshReply.Refreshed(TokenReply(id(now + 3600), "r2")) }
    val s = session()
    assertEquals(id(now + 3600), s.token(null))
    assertEquals(listOf("r1"), asked)
    assertEquals("r2", stored?.refreshToken)
    // The fresh token is used as it is.
    assertEquals(id(now + 3600), s.token(null))
    assertEquals(1, asked.size)
  }

  @Test
  fun keepsTheRefreshTokenWhenTheIssuerSendsNoNewOne() {
    stored = OidcTokens(config.issuer, config.clientId, id(now - 5), "r1")
    reply = { RefreshReply.Refreshed(TokenReply(id(now + 3600), null)) }
    session().token(null)
    assertEquals("r1", stored?.refreshToken)
  }

  @Test
  fun aRefusedRefreshAsksForASignInAndDropsTheRefreshToken() {
    stored = OidcTokens(config.issuer, config.clientId, id(now - 5), "r1")
    reply = { RefreshReply.Refused("invalid_grant") }
    val s = session()
    val e = assertThrows(SignInRequired::class.java) { s.token(null) }
    assertEquals(OidcSession.LAPSED.en(), e.en())
    assertEquals(OidcStatus.Lapsed("ada@example.com"), s.status.value)
    assertNull(stored?.refreshToken)
    // No further call to the issuer until the person signs in again.
    assertThrows(SignInRequired::class.java) { s.token(null) }
    assertEquals(1, asked.size)
    s.signedIn(TokenReply(id(now + 3600), "r9"))
    assertEquals(id(now + 3600), s.token(null))
  }

  @Test
  fun anUnreachableIssuerDoesNotSignOut() {
    stored = OidcTokens(config.issuer, config.clientId, id(now + 30), "r1")
    reply = { RefreshReply.Unreachable("timeout") }
    val s = session()
    // Still valid: sent as it is.
    assertEquals(id(now + 30), s.token(null))
    now += 60
    val e = assertThrows(IOException::class.java) { s.token(null) }
    assertFalse(e is SignInRequired)
    assertEquals("r1", stored?.refreshToken)
    reply = { RefreshReply.Refreshed(TokenReply(id(now + 3600), null)) }
    assertEquals(id(now + 3600), s.token(null))
  }

  @Test
  fun aTokenTheServerRefusedIsRenewedOnce() {
    stored = OidcTokens(config.issuer, config.clientId, id(now + 3600), "r1")
    val fresh = id(now + 7200)
    reply = { RefreshReply.Refreshed(TokenReply(fresh, null)) }
    val s = session()
    val first = s.token(null)
    assertEquals(fresh, s.token(rejected = first))
    // A request that was refused with the old token meanwhile gets the fresh one without another renewal.
    assertEquals(fresh, s.token(rejected = first))
    // The fresh token refused right away is not renewed again: the 401 stands.
    assertEquals(fresh, s.token(rejected = fresh))
    assertEquals(1, asked.size)
  }

  @Test
  fun withoutARefreshTokenExpiryEndsTheSignIn() {
    val s = session()
    s.signedIn(TokenReply(id(now + 3600), null))
    assertEquals(OidcStatus.SignedIn("ada@example.com", now + 3600, renews = false), s.status.value)
    now += 3600
    assertThrows(SignInRequired::class.java) { s.token(null) }
    assertEquals(OidcStatus.Lapsed("ada@example.com"), s.status.value)
  }

  @Test
  fun signingOutRemovesTheTokens() {
    val s = session()
    s.signedIn(TokenReply(id(now + 3600), "r1"))
    s.signOut()
    assertNull(stored)
    assertEquals(OidcStatus.SignedOut, s.status.value)
    assertEquals(OidcSession.NOT_SIGNED_IN.en(), assertThrows(SignInRequired::class.java) { s.token(null) }.en())
  }
}
