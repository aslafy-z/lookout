package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.aws.AwsCredentials
import casa.nerds.lookout.cloud.aws.AwsSso
import casa.nerds.lookout.cloud.aws.EksToken
import casa.nerds.lookout.cloud.aws.Expiring
import casa.nerds.lookout.cloud.aws.SsoClient
import casa.nerds.lookout.cloud.aws.Sts
import casa.nerds.lookout.text.txt
import java.time.Instant
import okhttp3.OkHttpClient

/** The clients of every cloud, on one HTTP client. The endpoints are parameters so tests can stand in for the clouds. */
class CloudClients(
  http: OkHttpClient,
  val sts: Sts = Sts(http),
  val stsEndpoint: (String) -> String = EksToken::stsEndpoint,
  val sso: AwsSso = AwsSso(http),
  val google: GoogleOAuth = GoogleOAuth(http),
  val entra: EntraId = EntraId(http),
  val digitalOcean: DigitalOceanApi = DigitalOceanApi(http),
  val rancher: RancherApi = RancherApi(http),
  /** Rancher's API base for the host of a kubeconfig. */
  val rancherBase: (CloudPlugin.Rancher) -> String = { it.base },
)

/**
 * The [Minter] of one cluster, as its exec plugin would make the token. It keeps in memory what
 * is worth more than one token: the temporary credentials of an assumed role or of an IAM
 * Identity Center role, until they near their end, for the sign-in they were made from only.
 */
class CloudMinter(private val plugin: CloudPlugin, private val clients: CloudClients) : Minter {
  /** The temporary [credentials] of a role, and the [source] they were made from. */
  private class Role(val source: CloudCredentials, val credentials: Expiring)

  @Volatile private var role: Role? = null

  /** The IAM Identity Center sign-in as last renewed: a call that fails after the renewal gives it to nobody, and its refresh token may serve once. */
  @Volatile private var renewed: CloudCredentials.AwsSso? = null

  override fun mint(credentials: CloudCredentials, now: Long): Mint =
    when (credentials) {
      is CloudCredentials.AwsKeys -> {
        val signer = credentials.roleArn?.let { arn -> role(credentials, now) { clients.sts.assumeRole(keys(credentials, now), arn, credentials.region, Instant.ofEpochSecond(now), credentials.externalId) } } ?: keys(credentials, now)
        Mint(eks(signer, credentials.region, now))
      }
      is CloudCredentials.AwsSso -> sso(credentials, now)
      is CloudCredentials.Google -> {
        val tokens = clients.google.refresh(credentials.clientId, credentials.clientSecret, credentials.refreshToken, now)
        Mint(MintedToken(tokens.accessToken, tokens.expiresAt), tokens.refreshToken?.takeIf { it != credentials.refreshToken }?.let { credentials.copy(refreshToken = it) })
      }
      is CloudCredentials.AzureUser -> {
        val aks = plugin as CloudPlugin.Aks
        val tokens = clients.entra.refresh(aks.cloud, credentials.tenantId, credentials.clientId, aks.serverId, credentials.refreshToken, now)
        // Entra ID rotates the refresh token on every use; the new one is kept.
        Mint(MintedToken(tokens.accessToken, tokens.expiresAt), tokens.refreshToken?.takeIf { it != credentials.refreshToken }?.let { credentials.copy(refreshToken = it) })
      }
      is CloudCredentials.AzureServicePrincipal -> {
        val aks = plugin as CloudPlugin.Aks
        val tokens = clients.entra.clientCredentials(aks.cloud, credentials.tenantId, credentials.clientId, credentials.clientSecret, aks.serverId, now)
        Mint(MintedToken(tokens.accessToken, tokens.expiresAt))
      }
      is CloudCredentials.DigitalOcean -> {
        val (token, expiresAt) = clients.digitalOcean.clusterToken(credentials.apiToken, (plugin as CloudPlugin.DigitalOcean).clusterId)
        Mint(MintedToken(token, expiresAt))
      }
      is CloudCredentials.Rancher -> Mint(MintedToken(credentials.apiKey, null))
    }

  override fun forget() {
    role = null
    renewed = null
  }

  /** The key [credentials] hold, unless it was the session of an MFA code and that ended. */
  private fun keys(credentials: CloudCredentials.AwsKeys, now: Long): AwsCredentials {
    if (credentials.expiresAt?.let { it <= now } == true) throw CredentialsRefused(txt(R.string.oidc_lapsed), ended = true)
    return AwsCredentials(credentials.accessKeyId, credentials.secretAccessKey, credentials.sessionToken)
  }

  /** The EKS token of the cluster, signed with [signer]. */
  fun eks(signer: AwsCredentials, region: String, now: Long): MintedToken {
    val eks = plugin as CloudPlugin.Eks
    return MintedToken(EksToken.token(signer, eks.clusterId, region, Instant.ofEpochSecond(now), clients.stsEndpoint(region)), now + EksToken.LIFETIME_SECONDS)
  }

  /**
   * The role credentials of IAM Identity Center, from the access token while it lasts, from the
   * refresh token after. Both spent, the person signs in again.
   */
  private fun sso(credentials: CloudCredentials.AwsSso, now: Long): Mint {
    val known = renewed?.takeIf { source(it) == source(credentials) && it.accessTokenExpiresAt > credentials.accessTokenExpiresAt }
    var current = known?.copy(who = credentials.who) ?: credentials
    val signer =
      role(credentials, now) {
        if (current.accessTokenExpiresAt - now <= CloudSession.MARGIN_SECONDS) {
          val refresh = current.refreshToken?.takeIf { current.clientExpiresAt > now } ?: throw CredentialsRefused(txt(R.string.cloud_sso_ended), ended = true)
          val token = clients.sso.refresh(current.ssoRegion, SsoClient(current.clientId, current.clientSecret, current.clientExpiresAt), refresh, now)
          current = current.copy(accessToken = token.accessToken, accessTokenExpiresAt = token.expiresAt, refreshToken = token.refreshToken)
          renewed = current
        }
        val permissionSet = clients.sso.roleCredentials(current.ssoRegion, current.accessToken, current.accountId, current.roleName)
        current.roleArn?.let { arn -> clients.sts.assumeRole(permissionSet.credentials, arn, current.region, Instant.ofEpochSecond(now), current.externalId) } ?: permissionSet
      }
    return Mint(eks(signer, credentials.region, now), current.takeIf { it != credentials })
  }

  /** The kept credentials of the role [credentials] lead to while they last past the margin, else [fetch]ed anew. */
  private fun role(credentials: CloudCredentials, now: Long, fetch: () -> Expiring): AwsCredentials {
    val from = source(credentials)
    role?.takeIf { it.source == from && it.credentials.expiresAt - now > CloudSession.MARGIN_SECONDS + EksToken.LIFETIME_SECONDS }?.let { return it.credentials.credentials }
    return fetch().also { role = Role(from, it) }.credentials
  }

  /** What of [credentials] makes them the same sign-in: not the tokens, renewed under way, nor whose they are, told by the cloud afterwards. */
  private fun source(credentials: CloudCredentials): CloudCredentials =
    when (credentials) {
      is CloudCredentials.AwsKeys -> credentials.copy(who = null)
      is CloudCredentials.AwsSso -> credentials.copy(accessToken = "", accessTokenExpiresAt = 0, refreshToken = null, who = null)
      else -> credentials
    }
}
