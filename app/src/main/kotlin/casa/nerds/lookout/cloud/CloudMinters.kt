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
 * Identity Center role, until they near their end.
 */
class CloudMinter(private val plugin: CloudPlugin, private val clients: CloudClients) : Minter {
  private var role: Expiring? = null

  override fun mint(credentials: CloudCredentials, now: Long): Mint =
    when (credentials) {
      is CloudCredentials.AwsKeys -> {
        val keys = AwsCredentials(credentials.accessKeyId, credentials.secretAccessKey, credentials.sessionToken)
        val signer = credentials.roleArn?.let { arn -> role(now) { clients.sts.assumeRole(keys, arn, credentials.region, Instant.ofEpochSecond(now)) } } ?: keys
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
    var renewed: CloudCredentials.AwsSso? = null
    val signer =
      role(now) {
        var current = credentials
        if (current.accessTokenExpiresAt - now <= CloudSession.MARGIN_SECONDS) {
          val refresh = current.refreshToken?.takeIf { current.clientExpiresAt > now } ?: throw CredentialsRefused(txt(R.string.cloud_sso_ended))
          val token = clients.sso.refresh(current.ssoRegion, SsoClient(current.clientId, current.clientSecret, current.clientExpiresAt), refresh, now)
          current = current.copy(accessToken = token.accessToken, accessTokenExpiresAt = token.expiresAt, refreshToken = token.refreshToken)
          renewed = current
        }
        val permissionSet = clients.sso.roleCredentials(current.ssoRegion, current.accessToken, current.accountId, current.roleName)
        current.roleArn?.let { arn -> clients.sts.assumeRole(permissionSet.credentials, arn, current.region, Instant.ofEpochSecond(now)) } ?: permissionSet
      }
    return Mint(eks(signer, credentials.region, now), renewed)
  }

  /** The cached role credentials while they last past the margin, else [fetch]ed anew. */
  private fun role(now: Long, fetch: () -> Expiring): AwsCredentials {
    role?.takeIf { it.expiresAt - now > CloudSession.MARGIN_SECONDS + EksToken.LIFETIME_SECONDS }?.let { return it.credentials }
    return fetch().also { role = it }.credentials
  }
}
