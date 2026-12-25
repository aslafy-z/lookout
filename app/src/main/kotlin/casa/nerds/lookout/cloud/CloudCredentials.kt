package casa.nerds.lookout.cloud

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a cloud sign-in keeps on the phone for one cluster, encrypted at rest
 * (`store/CloudCredentialStore.kt`), never logged and never shown once entered. [who] is
 * what the cloud said of the identity when it was checked, the one part a screen shows.
 */
@Serializable
sealed interface CloudCredentials {
  val provider: CloudProvider
  val who: String?

  /**
   * An IAM access key, with the session token of temporary keys, and the role to assume with it,
   * with the external ID it asks for. With an MFA code, the key is the one of the session it
   * opened for [mfa], which ends at [expiresAt].
   */
  @Serializable
  @SerialName("aws-keys")
  data class AwsKeys(
    val accessKeyId: String,
    val secretAccessKey: String,
    val sessionToken: String? = null,
    val roleArn: String? = null,
    val region: String,
    override val who: String? = null,
    val externalId: String? = null,
    val expiresAt: Long? = null,
    val mfa: MfaUser? = null,
  ) : CloudCredentials {
    override val provider
      get() = CloudProvider.EKS

    override fun toString() = "AwsKeys(region=$region, <redacted>)"
  }

  /**
   * IAM Identity Center: the client Lookout registered, its access token and refresh token, and
   * the role of the account whose credentials it asks for; [roleArn] is assumed with them when
   * set, as a profile with `role_arn` and an IAM Identity Center `source_profile` does.
   */
  @Serializable
  @SerialName("aws-sso")
  data class AwsSso(
    val startUrl: String,
    val ssoRegion: String,
    val accountId: String,
    val roleName: String,
    val region: String,
    val clientId: String,
    val clientSecret: String,
    val clientExpiresAt: Long,
    val accessToken: String,
    val accessTokenExpiresAt: Long,
    val refreshToken: String? = null,
    override val who: String? = null,
    val roleArn: String? = null,
    val externalId: String? = null,
  ) : CloudCredentials {
    override val provider
      get() = CloudProvider.EKS

    override fun toString() = "AwsSso(startUrl=$startUrl, accountId=$accountId, roleName=$roleName, <redacted>)"
  }

  /** A Google account, through the person's own OAuth client of the Desktop type. */
  @Serializable
  @SerialName("google")
  data class Google(val clientId: String, val clientSecret: String, val refreshToken: String, override val who: String? = null) : CloudCredentials {
    override val provider
      get() = CloudProvider.GKE

    override fun toString() = "Google(<redacted>)"
  }

  /** A person of Microsoft Entra ID, signed in with a device code. */
  @Serializable
  @SerialName("azure-user")
  data class AzureUser(val tenantId: String, val clientId: String, val refreshToken: String, override val who: String? = null) : CloudCredentials {
    override val provider
      get() = CloudProvider.AKS

    override fun toString() = "AzureUser(tenantId=$tenantId, <redacted>)"
  }

  /** A service principal of Microsoft Entra ID and its client secret. */
  @Serializable
  @SerialName("azure-spn")
  data class AzureServicePrincipal(val tenantId: String, val clientId: String, val clientSecret: String, override val who: String? = null) : CloudCredentials {
    override val provider
      get() = CloudProvider.AKS

    override fun toString() = "AzureServicePrincipal(tenantId=$tenantId, <redacted>)"
  }

  /** A DigitalOcean API token. */
  @Serializable
  @SerialName("digitalocean")
  data class DigitalOcean(val apiToken: String, override val who: String? = null) : CloudCredentials {
    override val provider
      get() = CloudProvider.DIGITALOCEAN

    override fun toString() = "DigitalOcean(<redacted>)"
  }

  /** A Rancher API key, `token-xxxxx:secret`, the bearer token itself. */
  @Serializable
  @SerialName("rancher")
  data class Rancher(val apiKey: String, override val who: String? = null) : CloudCredentials {
    override val provider
      get() = CloudProvider.RANCHER

    override fun toString() = "Rancher(<redacted>)"
  }
}
