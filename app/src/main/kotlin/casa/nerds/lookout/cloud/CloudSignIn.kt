package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.aws.AwsCredentials
import casa.nerds.lookout.oidc.AuthAnswer
import casa.nerds.lookout.oidc.AuthCode
import casa.nerds.lookout.oidc.DeviceFlow
import casa.nerds.lookout.oidc.DeviceGrant
import casa.nerds.lookout.oidc.DevicePoll
import casa.nerds.lookout.oidc.DeviceState
import casa.nerds.lookout.oidc.LoopbackRedirect
import casa.nerds.lookout.oidc.SignInState
import casa.nerds.lookout.oidc.txt
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** What the person entered or chose in the sheet of a cloud; secrets are never printed. */
sealed interface CloudInput {
  /** An access key, then [roleArn] assumed with it when there is one, with the [externalId] and the [mfa] it asks for. */
  data class AwsKeys(
    val accessKeyId: String,
    val secretAccessKey: String,
    val sessionToken: String?,
    val roleArn: String?,
    val region: String,
    val externalId: String? = null,
    val mfa: Mfa? = null,
  ) : CloudInput {
    override fun toString() = "AwsKeys(<redacted>)"
  }

  /** The [code] the MFA device [serial] shows, or null for the session that a code of it already opened for another cluster. */
  data class Mfa(val serial: String, val code: String?) {
    override fun toString() = "Mfa(<redacted>)"
  }

  /** IAM Identity Center, then [roleArn] assumed with its credentials when there is one, with the [externalId] it asks for. */
  data class AwsSso(val startUrl: String, val ssoRegion: String, val accountId: String, val roleName: String, val region: String, val roleArn: String? = null, val externalId: String? = null) : CloudInput

  data class Google(val clientId: String, val clientSecret: String) : CloudInput {
    override fun toString() = "Google(<redacted>)"
  }

  data class AzureUser(val tenantId: String, val clientId: String) : CloudInput

  data class AzureServicePrincipal(val tenantId: String, val clientId: String, val clientSecret: String) : CloudInput {
    override fun toString() = "AzureServicePrincipal(<redacted>)"
  }

  data class DigitalOcean(val apiToken: String) : CloudInput {
    override fun toString() = "DigitalOcean(<redacted>)"
  }

  data class Rancher(val apiKey: String) : CloudInput {
    override fun toString() = "Rancher(<redacted>)"
  }
}

/**
 * One sign-in of a cloud for [session]'s cluster, as a flow of what to show; it ends on Done or
 * Failed. Every way checks the credentials before keeping them: the token they make is sent
 * where the cluster would send it (STS for EKS), or the cloud says whose they are.
 * [returnTo] is where the browser goes once Google's redirect is in, [opened] gives the session
 * another cluster has from an MFA code.
 */
class CloudSignIn(
  private val session: CloudSession,
  private val minter: CloudMinter,
  private val clients: CloudClients,
  private val returnTo: String,
  private val now: () -> Long = { System.currentTimeMillis() / 1000 },
  private val io: CoroutineDispatcher = Dispatchers.IO,
  private val opened: (MfaUser) -> CloudCredentials.AwsKeys? = { null },
) {
  private val plugin = session.plugin

  fun run(input: CloudInput): Flow<SignInState> = flow {
    emit(SignInState.Starting)
    try {
      when (input) {
        is CloudInput.AwsKeys -> keys(input)
        is CloudInput.AwsSso -> sso(input)
        is CloudInput.Google -> google(input)
        is CloudInput.AzureUser -> azure(input)
        is CloudInput.AzureServicePrincipal -> {
          val aks = plugin as CloudPlugin.Aks
          val tokens = withContext(io) { clients.entra.clientCredentials(aks.cloud, input.tenantId, input.clientId, input.clientSecret, aks.serverId, now()) }
          done(CloudCredentials.AzureServicePrincipal(input.tenantId, input.clientId, input.clientSecret, who = input.clientId), MintedToken(tokens.accessToken, tokens.expiresAt))
        }
        is CloudInput.DigitalOcean -> {
          val (token, expiresAt) = withContext(io) { clients.digitalOcean.clusterToken(input.apiToken, (plugin as CloudPlugin.DigitalOcean).clusterId) }
          val who = withContext(io) { clients.digitalOcean.accountEmail(input.apiToken) }
          done(CloudCredentials.DigitalOcean(input.apiToken, who), MintedToken(token, expiresAt))
        }
        is CloudInput.Rancher -> {
          val rancher = plugin as CloudPlugin.Rancher
          val who = withContext(io) { clients.rancher.owner(clients.rancherBase(rancher), input.apiKey, rancher.clusterId) }
          done(CloudCredentials.Rancher(input.apiKey, who), MintedToken(input.apiKey, null))
        }
      }
    } catch (e: IOException) {
      emit(SignInState.Failed(e.txt()))
    } catch (e: IllegalArgumentException) {
      // An address or a header that cannot be sent as it was entered. Its own message may hold the value.
      emit(SignInState.Failed(txt(R.string.cloud_not_sendable)))
    }
  }

  /** An access key. A code of MFA serves once: what is kept then is the session it opens, not the key. */
  private suspend fun FlowCollector<SignInState>.keys(input: CloudInput.AwsKeys) {
    val own = CloudCredentials.AwsKeys(input.accessKeyId, input.secretAccessKey, input.sessionToken, input.roleArn, input.region, externalId = input.externalId)
    val mfa = input.mfa ?: return keep(own)
    val user = MfaUser(input.accessKeyId, mfa.serial)
    if (mfa.code == null) {
      val other = opened(user) ?: return emit(SignInState.Failed(txt(R.string.cloud_mfa_over)))
      return keep(own.copy(accessKeyId = other.accessKeyId, secretAccessKey = other.secretAccessKey, sessionToken = other.sessionToken, expiresAt = other.expiresAt, mfa = user))
    }
    val key = AwsCredentials(input.accessKeyId, input.secretAccessKey, input.sessionToken)
    val session = withContext(io) { clients.sts.sessionToken(key, mfa.serial, mfa.code, input.region, Instant.ofEpochSecond(now())) }
    keep(own.copy(accessKeyId = session.credentials.accessKeyId, secretAccessKey = session.credentials.secretAccessKey, sessionToken = session.credentials.sessionToken, expiresAt = session.expiresAt, mfa = user))
  }

  /** AWS credentials: the token they make, and STS saying whose it is. */
  private suspend fun FlowCollector<SignInState>.keep(credentials: CloudCredentials) {
    val mint = withContext(io) { minter.mint(credentials, now()) }
    val arn = withContext(io) { clients.sts.callerArn(mint.token.token, (plugin as CloudPlugin.Eks).clusterId) }
    val kept =
      when (val fresh = mint.renewed ?: credentials) {
        is CloudCredentials.AwsKeys -> fresh.copy(who = arn)
        is CloudCredentials.AwsSso -> fresh.copy(who = arn)
        else -> fresh
      }
    done(kept, mint.token)
  }

  private suspend fun FlowCollector<SignInState>.sso(input: CloudInput.AwsSso) {
    val client = withContext(io) { clients.sso.register(input.ssoRegion, now()) }
    val grant = withContext(io) { clients.sso.authorize(input.ssoRegion, client, input.startUrl) }
    val token = device(grant) { withContext(io) { clients.sso.poll(input.ssoRegion, client, grant.deviceCode, now()) } } ?: return
    keep(
      CloudCredentials.AwsSso(
        startUrl = input.startUrl,
        ssoRegion = input.ssoRegion,
        accountId = input.accountId,
        roleName = input.roleName,
        region = input.region,
        roleArn = input.roleArn,
        externalId = input.externalId,
        clientId = client.clientId,
        clientSecret = client.clientSecret,
        clientExpiresAt = client.expiresAt,
        accessToken = token.accessToken,
        accessTokenExpiresAt = token.expiresAt,
        refreshToken = token.refreshToken,
      )
    )
  }

  private suspend fun FlowCollector<SignInState>.google(input: CloudInput.Google) {
    // Any free port: Google takes every port of a loopback redirect for a Desktop client.
    withContext(io) { LoopbackRedirect.open(listOf(0), returnTo) }.use { loopback ->
      val request = AuthCode.request(loopback.uri)
      emit(SignInState.Browser(clients.google.authorizationUrl(input.clientId, request)))
      when (val answer = loopback.await(request)) {
        is AuthAnswer.Refused -> emit(SignInState.Failed(txt(R.string.cloud_google_refused, answer.reason)))
        is AuthAnswer.Code -> {
          val tokens = withContext(io) { clients.google.exchange(input.clientId, input.clientSecret, answer.code, request, now()) }
          val refresh = tokens.refreshToken ?: return emit(SignInState.Failed(txt(R.string.cloud_no_refresh_token)))
          if (jwtClaim(tokens.idToken, "nonce") != request.nonce) return emit(SignInState.Failed(txt(R.string.oidc_token_other_sign_in)))
          done(CloudCredentials.Google(input.clientId, input.clientSecret, refresh, jwtClaim(tokens.idToken, "email")), MintedToken(tokens.accessToken, tokens.expiresAt))
        }
      }
    }
  }

  private suspend fun FlowCollector<SignInState>.azure(input: CloudInput.AzureUser) {
    val aks = plugin as CloudPlugin.Aks
    val grant = withContext(io) { clients.entra.deviceCode(aks.cloud, input.tenantId, input.clientId, aks.serverId) }
    val tokens = device(grant) { withContext(io) { clients.entra.poll(aks.cloud, input.tenantId, input.clientId, grant.deviceCode, now()) } } ?: return
    val refresh = tokens.refreshToken ?: return emit(SignInState.Failed(txt(R.string.cloud_no_refresh_token)))
    val who = jwtClaim(tokens.idToken, "preferred_username", "email", "upn") ?: jwtClaim(tokens.accessToken, "upn", "unique_name")
    done(CloudCredentials.AzureUser(input.tenantId, input.clientId, refresh, who), MintedToken(tokens.accessToken, tokens.expiresAt))
  }

  /** Shows the code of [grant] and polls until it is approved; null when the sign-in ended without, which was said. */
  private suspend fun <T> FlowCollector<SignInState>.device(grant: DeviceGrant, poll: suspend () -> DevicePoll<T>): T? {
    emit(SignInState.Device(grant.userCode, grant.verificationUri, grant.verificationUriComplete ?: grant.verificationUri, DeviceFlow.start(grant, now()).deadline))
    return when (val end = DeviceFlow.await(grant, now, poll)) {
      is DeviceState.Signed -> end.tokens
      is DeviceState.Ended -> null.also { emit(SignInState.Failed(end.txt())) }
      is DeviceState.Waiting -> null
    }
  }

  private suspend fun FlowCollector<SignInState>.done(credentials: CloudCredentials, token: MintedToken) {
    withContext(io) { session.signedIn(credentials, token) }
    emit(SignInState.Done(credentials.who))
  }
}
