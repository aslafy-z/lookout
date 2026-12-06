package casa.nerds.lookout.oidc

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** One authorization code request: what is sent to the issuer and what its answer must match. */
data class AuthRequest(val state: String, val nonce: String, val verifier: String, val redirectUri: String) {
  override fun toString() = "AuthRequest(redirectUri=$redirectUri, <redacted>)"

  /** The address to open in the browser. */
  fun url(authorizationEndpoint: String, config: OidcConfig): String {
    val query =
      listOf(
          "response_type" to "code",
          "client_id" to config.clientId,
          "redirect_uri" to redirectUri,
          "scope" to config.scopes.joinToString(" "),
          "state" to state,
          "nonce" to nonce,
          "code_challenge" to AuthCode.challenge(verifier),
          "code_challenge_method" to "S256",
        )
        .joinToString("&") { (k, v) -> k + "=" + AuthCode.enc(v) }
    return authorizationEndpoint + (if ('?' in authorizationEndpoint) "&" else "?") + query
  }
}

/** What the issuer sent back on the redirect. */
sealed interface AuthAnswer {
  data class Code(val code: String) : AuthAnswer {
    override fun toString() = "Code(<redacted>)"
  }

  data class Refused(val reason: Txt) : AuthAnswer
}

/** The authorization code flow with PKCE (RFC 7636) on a loopback redirect (RFC 8252). */
object AuthCode {
  private val random = SecureRandom()
  private val base64 = Base64.getUrlEncoder().withoutPadding()

  fun request(redirectUri: String): AuthRequest = AuthRequest(state = token(), nonce = token(), verifier = token(), redirectUri = redirectUri)

  /** 32 random bytes as 43 base64url characters: the length RFC 7636 asks of a verifier. */
  private fun token(): String = base64.encodeToString(ByteArray(32).also(random::nextBytes))

  fun challenge(verifier: String): String = base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

  /** Reads the query of the redirect; an answer to another request (a wrong `state`) is refused. */
  fun answer(query: String, request: AuthRequest): AuthAnswer {
    val params =
      query.split('&').filter { it.isNotEmpty() }.associate { part ->
        URLDecoder.decode(part.substringBefore('='), "UTF-8") to URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
      }
    params["error"]?.let { return AuthAnswer.Refused(raw(listOfNotNull(it, params["error_description"]).joinToString(": "))) }
    if (params["state"] != request.state) return AuthAnswer.Refused(txt(R.string.oidc_answer_other_sign_in))
    val code = params["code"]?.takeIf { it.isNotEmpty() } ?: return AuthAnswer.Refused(txt(R.string.oidc_no_code))
    return AuthAnswer.Code(code)
  }

  fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
