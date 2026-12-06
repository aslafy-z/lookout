package casa.nerds.lookout.oidc

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** What a sign-in shows while it runs. */
sealed interface SignInState {
  data object Starting : SignInState

  /** The device grant: the person types [userCode] at [verificationUri]; [openUri] already holds the code when the issuer gives such an address. */
  data class Device(val userCode: String, val verificationUri: String, val openUri: String, val expiresAt: Long) : SignInState

  /** The authorization code flow: the person signs in at [url], and the browser comes back on its own. */
  data class Browser(val url: String) : SignInState

  data class Done(val who: String?) : SignInState

  data class Failed(val message: Txt) : SignInState
}

enum class SignInWay {
  /** The device grant when the issuer and the kubeconfig allow it, the redirect otherwise. */
  AUTO,
  REDIRECT,
}

/**
 * One sign-in to [session]'s issuer, as a flow of what to show; it ends on Done or Failed, and
 * stops when its collector does. [returnTo] is where the browser is sent once the redirect is
 * in, to bring the app back.
 */
class SignIn(
  private val session: OidcSession,
  private val issuer: OidcIssuer,
  private val returnTo: String,
  private val now: () -> Long = { System.currentTimeMillis() / 1000 },
  private val io: CoroutineDispatcher = Dispatchers.IO,
) {
  private val config = session.config

  fun run(way: SignInWay): Flow<SignInState> = flow {
    emit(SignInState.Starting)
    try {
      val discovery = withContext(io) { issuer.discovery() }
      val grant =
        if (way == SignInWay.AUTO && config.grant == GrantChoice.AUTO && discovery.deviceAuthorizationEndpoint != null) {
          // An issuer that lists the endpoint may still refuse it to this client: the redirect is tried then.
          try {
            withContext(io) { issuer.deviceAuthorize() }
          } catch (e: OidcException) {
            null
          }
        } else {
          null
        }
      if (grant != null) device(grant) else redirect(discovery)
    } catch (e: IOException) {
      emit(SignInState.Failed(e.txt()))
    }
  }

  private suspend fun FlowCollector<SignInState>.device(grant: DeviceGrant) {
    var state = DeviceFlow.start(grant, now())
    emit(SignInState.Device(grant.userCode, grant.verificationUri, grant.verificationUriComplete ?: grant.verificationUri, state.deadline))
    while (true) {
      delay((state.pollAt - now()).coerceAtLeast(0) * 1000)
      val due = DeviceFlow.due(state, now())
      val next = if (due is DeviceState.Waiting) DeviceFlow.next(due, withContext(io) { issuer.pollDevice(grant.deviceCode) }, now()) else due
      when (next) {
        is DeviceState.Waiting -> state = next
        is DeviceState.Signed -> return done(next.tokens)
        is DeviceState.Ended ->
          return emit(
            SignInState.Failed(
              when (next.why) {
                DeviceEnd.EXPIRED -> txt(R.string.oidc_code_expired)
                DeviceEnd.DENIED -> txt(R.string.oidc_sign_in_refused)
                DeviceEnd.FAILED -> next.detail?.let(::raw) ?: txt(R.string.oidc_sign_in_failed)
              }
            )
          )
      }
    }
  }

  private suspend fun FlowCollector<SignInState>.redirect(discovery: Discovery) {
    withContext(io) { LoopbackRedirect.open(config.redirectPorts, returnTo) }.use { loopback ->
      val request = AuthCode.request(loopback.uri)
      emit(SignInState.Browser(request.url(discovery.authorizationEndpoint, config)))
      when (val answer = loopback.await(request)) {
        is AuthAnswer.Refused -> emit(SignInState.Failed(txt(R.string.oidc_issuer_refused_sign_in, answer.reason)))
        is AuthAnswer.Code -> {
          val tokens = withContext(io) { issuer.exchange(answer.code, request) }
          // The nonce ties the ID token to the request made here.
          if (Jwt.claims(tokens.idToken)?.nonce != request.nonce) emit(SignInState.Failed(txt(R.string.oidc_token_other_sign_in))) else done(tokens)
        }
      }
    }
  }

  private suspend fun FlowCollector<SignInState>.done(tokens: TokenReply) {
    withContext(io) { session.signedIn(tokens) }
    emit(SignInState.Done(Jwt.claims(tokens.idToken)?.who))
  }
}
