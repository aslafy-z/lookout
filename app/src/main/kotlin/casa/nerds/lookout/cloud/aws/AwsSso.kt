// Ported in part from kubenav (https://github.com/kubenav/kubenav), cmd/kubenav/aws.go, AWSGetSSOConfig and AWSGetSSOToken.
// MIT License, Copyright (c) 2026 Rico Berger: see THIRD_PARTY_NOTICES at the root of this repository.
package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.Answer
import casa.nerds.lookout.cloud.CredentialsRefused
import casa.nerds.lookout.cloud.answer
import casa.nerds.lookout.cloud.decode
import casa.nerds.lookout.cloud.failure
import casa.nerds.lookout.cloud.passing
import casa.nerds.lookout.oidc.DeviceFlow
import casa.nerds.lookout.oidc.DeviceGrant
import casa.nerds.lookout.oidc.DevicePoll
import casa.nerds.lookout.text.txt
import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The OIDC client Lookout registers at IAM Identity Center for one sign-in, until [expiresAt] (epoch seconds). */
data class SsoClient(val clientId: String, val clientSecret: String, val expiresAt: Long) {
  override fun toString() = "SsoClient(<redacted>)"
}

/** The access token of IAM Identity Center, until [expiresAt] (epoch seconds), and the refresh token when it gives one. */
data class SsoToken(val accessToken: String, val expiresAt: Long, val refreshToken: String?) {
  override fun toString() = "SsoToken(<redacted>)"
}

/**
 * AWS IAM Identity Center (SSO) as the AWS CLI signs in to it: a public client registered for
 * the `sso:account:access` scope, the device authorization grant, and the short-lived
 * credentials of one role of one account. Each call blocks.
 */
class AwsSso(
  private val http: OkHttpClient,
  private val oidcEndpoint: (String) -> String = { AwsHosts.url("oidc", it) },
  private val portalEndpoint: (String) -> String = { AwsHosts.url("portal.sso", it) },
) {

  fun register(region: String, now: Long): SsoClient {
    val body = buildJsonObject {
      put("clientName", CLIENT_NAME)
      put("clientType", "public")
      putJsonArray("scopes") { add(JsonPrimitive("sso:account:access")) }
    }
    val answer = post(oidcEndpoint(region) + "/client/register", body.toString())
    val client = decode(Registered.serializer(), answer.body)
    if (answer.code != 200 || client?.clientId == null || client.clientSecret == null) throw oauthFailure(answer, R.string.cloud_what_sso_register)
    return SsoClient(client.clientId, client.clientSecret, client.clientSecretExpiresAt ?: (now + DEFAULT_CLIENT_LIFETIME))
  }

  fun authorize(region: String, client: SsoClient, startUrl: String): DeviceGrant {
    val body = buildJsonObject {
      put("clientId", client.clientId)
      put("clientSecret", client.clientSecret)
      put("startUrl", startUrl)
    }
    val answer = post(oidcEndpoint(region) + "/device_authorization", body.toString())
    val grant = decode(Authorization.serializer(), answer.body)
    if (answer.code != 200 || grant?.deviceCode == null || grant.userCode == null || grant.verificationUri == null) throw oauthFailure(answer, R.string.cloud_what_sso_start)
    return DeviceGrant(grant.deviceCode, grant.userCode, grant.verificationUri, grant.verificationUriComplete, grant.expiresIn ?: DEFAULT_DEVICE_LIFETIME, grant.interval ?: DeviceFlow.DEFAULT_INTERVAL)
  }

  /** One poll of the token endpoint with the device code. */
  fun poll(region: String, client: SsoClient, deviceCode: String, now: Long): DevicePoll<SsoToken> {
    val answer =
      try {
        token(region, client, "urn:ietf:params:oauth:grant-type:device_code", "deviceCode" to deviceCode)
      } catch (e: IOException) {
        return DevicePoll.Unreachable
      }
    tokens(answer, now, null)?.let { return DevicePoll.Granted(it) }
    return when (decode(TokenAnswer.serializer(), answer.body)?.error) {
      "authorization_pending" -> DevicePoll.Pending
      "slow_down" -> DevicePoll.SlowDown
      "expired_token" -> DevicePoll.Expired
      "access_denied" -> DevicePoll.Denied
      else -> if (answer.passing) DevicePoll.Unreachable else DevicePoll.Failed(oauthFailure(answer, R.string.cloud_what_sso_sign_in).message.orEmpty())
    }
  }

  /** A new access token for [refreshToken]; [CredentialsRefused] when it is spent. */
  fun refresh(region: String, client: SsoClient, refreshToken: String, now: Long): SsoToken {
    val answer = token(region, client, "refresh_token", "refreshToken" to refreshToken)
    return tokens(answer, now, refreshToken) ?: throw oauthFailure(answer, R.string.cloud_what_sso_renewal)
  }

  /** The credentials of [roleName] in [accountId], and when they end (epoch seconds). */
  fun roleCredentials(region: String, accessToken: String, accountId: String, roleName: String): Expiring {
    val url = (portalEndpoint(region) + "/federation/credentials").toHttpUrl().newBuilder().addQueryParameter("role_name", roleName).addQueryParameter("account_id", accountId).build()
    val answer = http.answer(Request.Builder().url(url).header("x-amz-sso_bearer_token", accessToken).header("Accept", "application/json").get().build())
    val role = decode(RoleAnswer.serializer(), answer.body)?.roleCredentials
    if (answer.code != 200 || role?.accessKeyId == null || role.secretAccessKey == null || role.expiration == null) {
      val said = decode(PortalError.serializer(), answer.body)?.message
      throw failure(answer, txt(R.string.cloud_what_sso_role), said)
    }
    return Expiring(AwsCredentials(role.accessKeyId, role.secretAccessKey, role.sessionToken), role.expiration / 1000)
  }

  private fun token(region: String, client: SsoClient, grantType: String, credential: Pair<String, String>): Answer {
    val body = buildJsonObject {
      put("clientId", client.clientId)
      put("clientSecret", client.clientSecret)
      put("grantType", grantType)
      put(credential.first, credential.second)
    }
    return post(oidcEndpoint(region) + "/token", body.toString())
  }

  private fun tokens(answer: Answer, now: Long, previousRefresh: String?): SsoToken? {
    if (answer.code != 200) return null
    val token = decode(TokenAnswer.serializer(), answer.body) ?: return null
    val access = token.accessToken?.takeIf { it.isNotEmpty() } ?: return null
    return SsoToken(access, now + (token.expiresIn ?: DEFAULT_TOKEN_LIFETIME), token.refreshToken?.takeIf { it.isNotEmpty() } ?: previousRefresh)
  }

  private fun post(url: String, json: String): Answer = http.answer(Request.Builder().url(url).header("Accept", "application/json").post(json.toRequestBody(JSON)).build())

  private fun oauthFailure(answer: Answer, what: Int): IOException {
    val error = decode(TokenAnswer.serializer(), answer.body)
    val said = listOfNotNull(error?.error, error?.errorDescription).joinToString(": ").ifEmpty { null }
    return failure(answer, txt(what), said)
  }

  @Serializable private data class Registered(val clientId: String? = null, val clientSecret: String? = null, val clientSecretExpiresAt: Long? = null)

  @Serializable
  private data class Authorization(
    val deviceCode: String? = null,
    val userCode: String? = null,
    val verificationUri: String? = null,
    val verificationUriComplete: String? = null,
    val expiresIn: Long? = null,
    val interval: Long? = null,
  )

  @Serializable
  private data class TokenAnswer(
    val accessToken: String? = null,
    val expiresIn: Long? = null,
    val refreshToken: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
  )

  @Serializable private data class RoleAnswer(val roleCredentials: Role? = null)

  @Serializable private data class Role(val accessKeyId: String? = null, val secretAccessKey: String? = null, val sessionToken: String? = null, val expiration: Long? = null)

  @Serializable private data class PortalError(val message: String? = null)

  private companion object {
    const val CLIENT_NAME = "Lookout"
    val JSON = "application/json".toMediaType()

    /** For an answer that tells no lifetime. */
    const val DEFAULT_DEVICE_LIFETIME = 600L
    const val DEFAULT_TOKEN_LIFETIME = 3600L
    const val DEFAULT_CLIENT_LIFETIME = 90L * 24 * 3600
  }
}
