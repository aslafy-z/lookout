package casa.nerds.lookout.oidc

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** An unsigned token with [payload] as its claims, as the tests of this package need them. */
fun jwt(payload: String): String {
  val enc = Base64.getUrlEncoder().withoutPadding()
  return enc.encodeToString("""{"alg":"RS256"}""".toByteArray()) + "." + enc.encodeToString(payload.toByteArray()) + ".c2ln"
}

class JwtTest {

  @Test
  fun readsWhoAndWhen() {
    val claims = Jwt.claims(jwt("""{"iss":"https://id.example.com","sub":"CgR0ZXN0","email":"ada@example.com","exp":1796560000,"nonce":"n1","aud":["a","b"]}"""))!!
    assertEquals("CgR0ZXN0", claims.subject)
    assertEquals("ada@example.com", claims.email)
    assertEquals("ada@example.com", claims.who)
    assertEquals(1796560000L, claims.expiresAt)
    assertEquals("n1", claims.nonce)
  }

  @Test
  fun fallsBackOnTheSubject() {
    val claims = Jwt.claims(jwt("""{"sub":"u-42","exp":1796560000.5}"""))!!
    assertEquals("u-42", claims.who)
    assertEquals(1796560000L, claims.expiresAt)
  }

  @Test
  fun toleratesMissingAndOddClaims() {
    val claims = Jwt.claims(jwt("""{"email":42,"exp":"soon"}"""))!!
    assertNull(claims.who)
    assertNull(claims.expiresAt)
  }

  @Test
  fun refusesWhatIsNotAJwt() {
    assertNull(Jwt.claims("opaque-token"))
    assertNull(Jwt.claims("a.b"))
    assertNull(Jwt.claims("a.!!!.c"))
    assertNull(Jwt.claims("a." + Base64.getUrlEncoder().encodeToString("[1]".toByteArray()) + ".c"))
    assertNull(Jwt.claims("a." + Base64.getUrlEncoder().encodeToString("not json".toByteArray()) + ".c"))
  }
}
