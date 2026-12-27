package casa.nerds.lookout.cloud

import casa.nerds.lookout.oidc.DeviceFlow
import casa.nerds.lookout.oidc.DeviceGrant
import casa.nerds.lookout.oidc.DevicePoll
import casa.nerds.lookout.text.Txt
import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** What a token endpoint gave: the access token until [expiresAt] (epoch seconds), a refresh token, and an ID token to tell who signed in. */
data class OAuthTokens(val accessToken: String, val expiresAt: Long?, val refreshToken: String?, val idToken: String?) {
  override fun toString() = "OAuthTokens(<redacted>)"
}

/**
 * The form posts of OAuth 2.0 to a token endpoint and a device authorization endpoint, as
 * Google and Microsoft Entra ID answer them. The access token is the bearer token, unlike the
 * OpenID Connect sign-in of `oidc/`, which sends the ID token.
 */
class OAuthEndpoint(private val http: OkHttpClient, private val tokenUrl: String) {

  /** Tokens for [form], or the failure the endpoint gave, [CredentialsRefused] when it refused them. [what] names the call. */
  fun tokens(form: Map<String, String>, now: Long, what: Txt, previousRefresh: String? = null): OAuthTokens {
    val answer = post(tokenUrl, form)
    return granted(answer, now, previousRefresh) ?: throw failure(answer, what, said(answer))
  }

  /** One poll with a device code; Microsoft says `authorization_declined` where RFC 8628 says `access_denied`. */
  fun poll(form: Map<String, String>, now: Long, what: Txt): DevicePoll<OAuthTokens> {
    val answer =
      try {
        post(tokenUrl, form)
      } catch (e: IOException) {
        return DevicePoll.Unreachable
      }
    granted(answer, now, null)?.let { return DevicePoll.Granted(it) }
    return when (decode(TokenAnswer.serializer(), answer.body)?.error) {
      "authorization_pending" -> DevicePoll.Pending
      "slow_down" -> DevicePoll.SlowDown
      "expired_token", "code_expired" -> DevicePoll.Expired
      "access_denied", "authorization_declined" -> DevicePoll.Denied
      else -> if (answer.passing) DevicePoll.Unreachable else DevicePoll.Failed(failure(answer, what, said(answer)).message.orEmpty())
    }
  }

  /** Asks [url] for a device code (RFC 8628, 3.1). */
  fun deviceCode(url: String, form: Map<String, String>, what: Txt): DeviceGrant {
    val answer = post(url, form)
    val grant = decode(DeviceAnswer.serializer(), answer.body)
    val uri = grant?.verificationUri ?: grant?.verificationUrl
    if (answer.code != 200 || grant?.deviceCode == null || grant.userCode == null || uri == null) throw failure(answer, what, said(answer))
    return DeviceGrant(grant.deviceCode, grant.userCode, uri, grant.verificationUriComplete, grant.expiresIn ?: DEFAULT_DEVICE_LIFETIME, grant.interval ?: DeviceFlow.DEFAULT_INTERVAL)
  }

  private fun post(url: String, form: Map<String, String>): Answer {
    val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
    return http.answer(Request.Builder().url(url).header("Accept", "application/json").post(body).build())
  }

  private fun granted(answer: Answer, now: Long, previousRefresh: String?): OAuthTokens? {
    if (answer.code != 200) return null
    val tokens = decode(TokenAnswer.serializer(), answer.body)?.takeIf { it.error == null } ?: return null
    val access = tokens.accessToken?.takeIf { it.isNotEmpty() } ?: return null
    return OAuthTokens(access, tokens.expiresIn?.let { now + it }, tokens.refreshToken?.takeIf { it.isNotEmpty() } ?: previousRefresh, tokens.idToken)
  }

  private fun said(answer: Answer): String? = decode(TokenAnswer.serializer(), answer.body)?.let { listOfNotNull(it.error, it.errorDescription?.lineSequence()?.firstOrNull()).joinToString(": ") }?.ifEmpty { null }

  @Serializable
  private data class TokenAnswer(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("id_token") val idToken: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
  )

  @Serializable
  private data class DeviceAnswer(
    @SerialName("device_code") val deviceCode: String? = null,
    @SerialName("user_code") val userCode: String? = null,
    @SerialName("verification_uri") val verificationUri: String? = null,
    @SerialName("verification_url") val verificationUrl: String? = null,
    @SerialName("verification_uri_complete") val verificationUriComplete: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    val interval: Long? = null,
  )

  private companion object {
    const val DEFAULT_DEVICE_LIFETIME = 900L
  }
}
