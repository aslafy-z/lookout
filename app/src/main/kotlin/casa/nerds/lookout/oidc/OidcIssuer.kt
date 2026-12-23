package casa.nerds.lookout.oidc

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import java.io.IOException
import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** The issuer answered an OAuth error, or something that is not what the protocol says. */
class OidcException(val error: String?, txt: Txt) : TxtIOException(txt)

/** The part of the discovery document Lookout uses. */
@Serializable
data class Discovery(
  val issuer: String,
  @SerialName("authorization_endpoint") val authorizationEndpoint: String,
  @SerialName("token_endpoint") val tokenEndpoint: String,
  @SerialName("device_authorization_endpoint") val deviceAuthorizationEndpoint: String? = null,
  @SerialName("token_endpoint_auth_methods_supported") val tokenAuthMethods: List<String> = emptyList(),
)

/** Renews an ID token; what a session needs of the issuer. */
fun interface TokenRefresher {
  fun refresh(refreshToken: String): RefreshReply
}

/**
 * The calls Lookout makes to an OpenID Connect issuer, each blocking. Nothing an answer holds
 * goes into a message but its `error` and `error_description`.
 */
class OidcIssuer(private val config: OidcConfig, private val http: OkHttpClient) : TokenRefresher {

  @Volatile private var found: Discovery? = null

  /** The discovery document, read once. */
  fun discovery(): Discovery {
    found?.let { return it }
    val request = Request.Builder().url(config.issuer + "/.well-known/openid-configuration").header("Accept", "application/json").get().build()
    val document =
      http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw OidcException(null, txt(R.string.oidc_discovery_http, config.issuer, response.code))
        decode(Discovery.serializer(), response.body.string()) ?: throw OidcException(null, txt(R.string.oidc_discovery_unreadable, config.issuer))
      }
    // The document of another issuer would send the client's secret and codes to that one.
    if (document.issuer.trimEnd('/') != config.issuer) throw OidcException(null, txt(R.string.oidc_discovery_other_issuer, config.issuer, document.issuer))
    return document.also { found = it }
  }

  /** Asks for a device code (RFC 8628, 3.1). */
  fun deviceAuthorize(): DeviceGrant {
    val endpoint = discovery().deviceAuthorizationEndpoint ?: throw OidcException(null, txt(R.string.oidc_no_device_endpoint))
    val form = FormBody.Builder().add("client_id", config.clientId).add("scope", config.scopes.joinToString(" "))
    config.clientSecret?.let { form.add("client_secret", it) }
    val (status, body) = post(endpoint, form, authenticate = false)
    val answer = decode(DeviceAnswer.serializer(), body)
    val uri = answer?.verificationUri ?: answer?.verificationUrl
    if (answer?.deviceCode == null || answer.userCode == null || uri == null) throw failure(body, status, txt(R.string.oidc_what_device_authorization))
    return DeviceGrant(answer.deviceCode, answer.userCode, uri, answer.verificationUriComplete, answer.expiresIn ?: DEFAULT_DEVICE_LIFETIME, answer.interval ?: DeviceFlow.DEFAULT_INTERVAL)
  }

  /** One poll of the token endpoint with a device code (RFC 8628, 3.4). */
  fun pollDevice(deviceCode: String): DevicePoll<TokenReply> {
    val form = FormBody.Builder().add("grant_type", "urn:ietf:params:oauth:grant-type:device_code").add("device_code", deviceCode).add("client_id", config.clientId)
    val (status, body) =
      try {
        post(discovery().tokenEndpoint, form)
      } catch (e: OidcException) {
        throw e
      } catch (e: IOException) {
        return DevicePoll.Unreachable
      }
    tokens(body)?.let { return DevicePoll.Granted(it) }
    return when (decode(TokenAnswer.serializer(), body)?.error) {
      "authorization_pending" -> DevicePoll.Pending
      "slow_down" -> DevicePoll.SlowDown
      "expired_token" -> DevicePoll.Expired
      "access_denied" -> DevicePoll.Denied
      else -> DevicePoll.Failed(failure(body, status, txt(R.string.oidc_what_device_sign_in)).message.orEmpty())
    }
  }

  /** Trades the code of the redirect for tokens, with the PKCE verifier of [request]. */
  fun exchange(code: String, request: AuthRequest): TokenReply {
    val form =
      FormBody.Builder()
        .add("grant_type", "authorization_code")
        .add("code", code)
        .add("redirect_uri", request.redirectUri)
        .add("code_verifier", request.verifier)
        .add("client_id", config.clientId)
    val (status, body) = post(discovery().tokenEndpoint, form)
    return tokens(body) ?: throw failure(body, status, txt(R.string.oidc_what_sign_in))
  }

  override fun refresh(refreshToken: String): RefreshReply {
    val form = FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refreshToken).add("client_id", config.clientId)
    val (status, body) =
      try {
        post(discovery().tokenEndpoint, form)
      } catch (e: IOException) {
        // A discovery page that answers an error is an issuer that is down too: it says nothing of the refresh token.
        return RefreshReply.Unreachable(e.message ?: e::class.simpleName.orEmpty())
      }
    tokens(body)?.let { return RefreshReply.Refreshed(it) }
    // A refusal deletes the refresh token, so only the token endpoint's own words are one: an error that names the
    // token or the client, or tokens without an ID token. A page, or JSON of what stands in front of it, is not.
    val answer = decode(TokenAnswer.serializer(), body)
    val refused = if (answer?.error != null) answer.error in REFUSALS else status in 200..299 && answer?.accessToken != null
    if (status in PASSING || !refused) return RefreshReply.Unreachable("HTTP $status")
    return RefreshReply.Refused(failure(body, status, txt(R.string.oidc_what_renewal)).message.orEmpty())
  }

  /** The status and body of a form POST. The client secret goes the way the issuer says it takes it, HTTP Basic unless it only lists the form. */
  private fun post(url: String, form: FormBody.Builder, authenticate: Boolean = true): Pair<Int, String> {
    val request = Request.Builder().url(url).header("Accept", "application/json")
    val secret = config.clientSecret
    if (authenticate && secret != null) {
      val methods = discovery().tokenAuthMethods
      if ("client_secret_basic" in methods || "client_secret_post" !in methods) {
        val pair = AuthCode.enc(config.clientId) + ":" + AuthCode.enc(secret)
        request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(pair.toByteArray()))
      } else {
        form.add("client_secret", secret)
      }
    }
    return http.newCall(request.post(form.build()).build()).execute().use { it.code to it.body.string() }
  }

  private fun tokens(body: String): TokenReply? {
    val answer = decode(TokenAnswer.serializer(), body) ?: return null
    if (answer.error != null) return null
    return answer.idToken?.takeIf { it.isNotEmpty() }?.let { TokenReply(it, answer.refreshToken?.takeIf { r -> r.isNotEmpty() }) }
  }

  private fun failure(body: String, status: Int, what: Txt): OidcException {
    val answer = decode(TokenAnswer.serializer(), body)
    val said = listOfNotNull(answer?.error, answer?.errorDescription).joinToString(": ")
    return when {
      said.isNotEmpty() -> OidcException(answer?.error, txt(R.string.oidc_issuer_refused, what, said))
      status in 200..299 -> OidcException(null, txt(R.string.oidc_no_id_token, what))
      else -> OidcException(null, txt(R.string.oidc_issuer_http, status, what))
    }
  }

  private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, body: String): T? =
    try {
      json.decodeFromString(serializer, body)
    } catch (e: SerializationException) {
      null
    } catch (e: IllegalArgumentException) {
      null
    }

  @Serializable
  private data class DeviceAnswer(
    @SerialName("device_code") val deviceCode: String? = null,
    @SerialName("user_code") val userCode: String? = null,
    @SerialName("verification_uri") val verificationUri: String? = null,
    /** What some issuers still call it. */
    @SerialName("verification_url") val verificationUrl: String? = null,
    @SerialName("verification_uri_complete") val verificationUriComplete: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    val interval: Long? = null,
  )

  @Serializable
  private data class TokenAnswer(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("id_token") val idToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
  )

  private companion object {
    val json = Json { ignoreUnknownKeys = true }

    /** For an issuer that tells no lifetime of its device code. */
    const val DEFAULT_DEVICE_LIFETIME = 300L

    /** The statuses that pass by themselves: a request timeout, a rate limit, a server error. */
    val PASSING = setOf(408, 429) + (500..599)

    /** The OAuth and OpenID Connect errors after which the same refresh token gives nothing more. */
    val REFUSALS =
      setOf("invalid_grant", "invalid_client", "unauthorized_client", "invalid_request", "invalid_scope", "unsupported_grant_type", "interaction_required", "login_required", "consent_required")
  }
}
