package casa.nerds.lookout.oidc

import kotlinx.serialization.Serializable

/** What a sign-in left on the phone for one cluster, with the issuer and client it was made with. */
@Serializable
data class OidcTokens(val issuer: String, val clientId: String, val idToken: String, val refreshToken: String? = null) {
  override fun toString() = "OidcTokens(issuer=$issuer, clientId=$clientId, <redacted>)"

  fun madeFor(config: OidcConfig) = issuer == config.issuer && clientId == config.clientId
}

/** The tokens of a successful answer of the token endpoint. */
data class TokenReply(val idToken: String, val refreshToken: String?) {
  override fun toString() = "TokenReply(<redacted>)"
}

/** How a refresh at the token endpoint went. */
sealed interface RefreshReply {
  data class Refreshed(val tokens: TokenReply) : RefreshReply

  /** The issuer answered and said no: the refresh token is spent, revoked or expired. */
  data class Refused(val reason: String) : RefreshReply

  /** No answer from the issuer; the refresh token may still be good. */
  data class Unreachable(val reason: String) : RefreshReply
}

enum class TokenStep {
  USE,
  REFRESH,
  SIGN_IN,
}

/** When the ID token is sent as it is, renewed first, or no longer enough. */
object TokenPlan {
  /** An ID token this close to its expiry is renewed before it is sent, so a slow request does not arrive with it expired. */
  const val MARGIN_SECONDS = 60L

  /**
   * [expiresAt] is the `exp` claim (null: the token tells none and is used until refused);
   * [rejected] when the API server just answered 401 to this very token.
   */
  fun decide(expiresAt: Long?, hasRefreshToken: Boolean, nowSeconds: Long, rejected: Boolean = false): TokenStep {
    val stale = rejected || (expiresAt != null && expiresAt - nowSeconds <= MARGIN_SECONDS)
    return when {
      !stale -> TokenStep.USE
      hasRefreshToken -> TokenStep.REFRESH
      // Inside the margin without a refresh token, the token is still worth sending until it expires.
      !rejected && expiresAt != null && expiresAt > nowSeconds -> TokenStep.USE
      else -> TokenStep.SIGN_IN
    }
  }
}
