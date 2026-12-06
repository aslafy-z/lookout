package casa.nerds.lookout.oidc

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** No request can be signed until the person signs in (again). Its message is what screens show. */
class SignInRequired(txt: Txt) : TxtIOException(txt)

/** Where the sign-in of one cluster stands. */
sealed interface OidcStatus {
  data object SignedOut : OidcStatus

  /** [expiresAt] is the `exp` of the ID token in epoch seconds; [renews] when a refresh token will renew it. */
  data class SignedIn(val who: String?, val expiresAt: Long?, val renews: Boolean) : OidcStatus

  /** The tokens are no longer enough: expired without a refresh token, or the refresh was refused. */
  data class Lapsed(val who: String?) : OidcStatus
}

/** Where the tokens of one cluster are kept. */
interface TokenStore {
  fun read(): OidcTokens?

  /** Null removes them. */
  fun write(tokens: OidcTokens?)
}

/** The token every request to the API server carries. [rejected] is the token a 401 just answered, to get another one. */
fun interface OidcBearer {
  fun token(rejected: String?): String
}

/**
 * The sign-in of one cluster: its tokens, renewed when [TokenPlan] says so. One call at a time,
 * so requests that go out together share one renewal.
 */
class OidcSession(
  val config: OidcConfig,
  private val refresher: TokenRefresher,
  private val store: TokenStore,
  private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) : OidcBearer {
  private var loaded = false
  private var tokens: OidcTokens? = null
  private var lapsed = false
  private var renewedAt: Long? = null

  private val _status = MutableStateFlow<OidcStatus>(OidcStatus.SignedOut)
  val status: StateFlow<OidcStatus> = _status.asStateFlow()

  /** Reads the stored tokens once; tokens made for another issuer or client are ignored. */
  @Synchronized
  fun load() {
    if (loaded) return
    tokens = store.read()?.takeIf { it.madeFor(config) }
    loaded = true
    tell()
  }

  @Synchronized
  override fun token(rejected: String?): String {
    load()
    val current = tokens ?: throw SignInRequired(NOT_SIGNED_IN)
    if (lapsed) throw SignInRequired(LAPSED)
    // A token renewed a moment ago and refused all the same is not renewed in a loop: the 401 is the answer.
    val refused = rejected == current.idToken && renewedAt?.let { now() - it < TokenPlan.MARGIN_SECONDS } != true
    val expiresAt = Jwt.claims(current.idToken)?.expiresAt
    return when (TokenPlan.decide(expiresAt, current.refreshToken != null, now(), refused)) {
      TokenStep.USE -> current.idToken
      TokenStep.SIGN_IN -> throw lapse(current)
      TokenStep.REFRESH ->
        when (val reply = refresher.refresh(current.refreshToken!!)) {
          is RefreshReply.Refreshed -> keep(current.copy(idToken = reply.tokens.idToken, refreshToken = reply.tokens.refreshToken ?: current.refreshToken)).idToken
          is RefreshReply.Refused -> throw lapse(current)
          is RefreshReply.Unreachable ->
            if (!refused && expiresAt != null && expiresAt > now()) current.idToken
            else throw TxtIOException(txt(R.string.oidc_renewal_failed, config.issuer, reply.reason))
        }
    }
  }

  /** Keeps the tokens of a sign-in that just succeeded. */
  @Synchronized
  fun signedIn(reply: TokenReply) {
    loaded = true
    keep(OidcTokens(config.issuer, config.clientId, reply.idToken, reply.refreshToken))
  }

  /** Removes the tokens from the phone. */
  @Synchronized
  fun signOut() {
    loaded = true
    tokens = null
    lapsed = false
    renewedAt = null
    store.write(null)
    tell()
  }

  private fun keep(fresh: OidcTokens): OidcTokens {
    tokens = fresh
    lapsed = false
    renewedAt = now()
    store.write(fresh)
    tell()
    return fresh
  }

  /** The refresh token is spent: it is dropped, the ID token stays to tell who was signed in. */
  private fun lapse(current: OidcTokens): SignInRequired {
    lapsed = true
    if (current.refreshToken != null) {
      tokens = current.copy(refreshToken = null)
      store.write(tokens)
    }
    tell()
    return SignInRequired(LAPSED)
  }

  private fun tell() {
    val current = tokens
    val claims = current?.let { Jwt.claims(it.idToken) }
    _status.value =
      when {
        current == null -> OidcStatus.SignedOut
        lapsed || TokenPlan.decide(claims?.expiresAt, current.refreshToken != null, now()) == TokenStep.SIGN_IN -> OidcStatus.Lapsed(claims?.who)
        else -> OidcStatus.SignedIn(claims?.who, claims?.expiresAt, current.refreshToken != null)
      }
  }

  companion object {
    val NOT_SIGNED_IN: Txt = txt(R.string.oidc_not_signed_in)
    val LAPSED: Txt = txt(R.string.oidc_lapsed)
  }
}
