package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.oidc.DeviceGrant
import casa.nerds.lookout.oidc.DevicePoll
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient

/** The Azure clouds Azure's kubelogin knows by `--environment`, each with its sign-in authority. */
@Serializable
enum class AzureCloud(val authority: String) {
  PUBLIC("https://login.microsoftonline.com"),
  CHINA("https://login.chinacloudapi.cn"),
  US_GOVERNMENT("https://login.microsoftonline.us");

  companion object {
    /** The cloud of an `--environment` value or `AZURE_ENVIRONMENT`; the public one when unset or unknown. */
    fun of(name: String?): AzureCloud =
      when (name?.lowercase()) {
        "azurechinacloud" -> CHINA
        "azureusgovernmentcloud", "azureusgovernment" -> US_GOVERNMENT
        else -> PUBLIC
      }
  }
}

/**
 * Microsoft Entra ID, as Azure's kubelogin gets a token for an AKS cluster: the v2.0 endpoints
 * of a tenant, for the `.default` scope of the cluster's server application. A person signs in
 * with the device code flow; a service principal with its client secret. [authority] gives the
 * address of a cloud.
 */
class EntraId(private val http: OkHttpClient, private val authority: (AzureCloud) -> String = { it.authority }) {

  private fun base(cloud: AzureCloud, tenant: String) = "${authority(cloud)}/$tenant/oauth2/v2.0"

  private fun endpoint(cloud: AzureCloud, tenant: String) = OAuthEndpoint(http, base(cloud, tenant) + "/token")

  fun deviceCode(cloud: AzureCloud, tenant: String, clientId: String, serverId: String): DeviceGrant =
    endpoint(cloud, tenant).deviceCode(base(cloud, tenant) + "/devicecode", mapOf("client_id" to clientId, "scope" to userScope(serverId)), txt(R.string.cloud_what_entra_start))

  fun poll(cloud: AzureCloud, tenant: String, clientId: String, deviceCode: String, now: Long): DevicePoll<OAuthTokens> =
    endpoint(cloud, tenant).poll(
      mapOf("grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "client_id" to clientId, "device_code" to deviceCode),
      now,
      txt(R.string.cloud_what_entra_sign_in),
    )

  fun refresh(cloud: AzureCloud, tenant: String, clientId: String, serverId: String, refreshToken: String, now: Long): OAuthTokens =
    endpoint(cloud, tenant).tokens(
      mapOf("grant_type" to "refresh_token", "client_id" to clientId, "refresh_token" to refreshToken, "scope" to userScope(serverId)),
      now,
      txt(R.string.cloud_what_entra_renewal),
      previousRefresh = refreshToken,
    )

  fun clientCredentials(cloud: AzureCloud, tenant: String, clientId: String, clientSecret: String, serverId: String, now: Long): OAuthTokens =
    endpoint(cloud, tenant).tokens(
      mapOf("grant_type" to "client_credentials", "client_id" to clientId, "client_secret" to clientSecret, "scope" to "$serverId/.default"),
      now,
      txt(R.string.cloud_what_entra_service_principal),
    )

  /** The cluster's scope, a refresh token, and an ID token that names the person. */
  private fun userScope(serverId: String) = "$serverId/.default offline_access openid profile"
}
