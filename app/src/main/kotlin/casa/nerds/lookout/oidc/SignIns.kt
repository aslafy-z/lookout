package casa.nerds.lookout.oidc

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** The sign-in that is running, and for which cluster. */
data class RunningSignIn(val cluster: String, val state: SignInState)

/**
 * The OpenID Connect sessions of the stored clusters, one per cluster and sign-in configuration,
 * and the one sign-in that may run at a time. A sign-in runs on [scope], so it goes on while the
 * app is behind the browser.
 */
class SignIns(
  private val scope: CoroutineScope,
  private val store: (String) -> TokenStore,
  private val http: (OidcConfig) -> OkHttpClient,
  private val returnTo: String,
  private val onSignedIn: (String) -> Unit,
) {
  private class Entry(val session: OidcSession, val issuer: OidcIssuer)

  private val entries = ConcurrentHashMap<String, Entry>()

  private val _running = MutableStateFlow<RunningSignIn?>(null)
  val running: StateFlow<RunningSignIn?> = _running.asStateFlow()
  private var job: Job? = null

  /** The session of [cluster]; a kubeconfig imported again with another issuer or client gets a new one. Reads the stored tokens, so off the main thread. */
  fun session(cluster: String, config: OidcConfig): OidcSession = entry(cluster, config).session.also { it.load() }

  private fun entry(cluster: String, config: OidcConfig): Entry =
    entries.compute(cluster) { _, old ->
      old?.takeIf { it.session.config == config } ?: OidcIssuer(config, http(config)).let { issuer -> Entry(OidcSession(config, issuer, store(cluster)), issuer) }
    }!!

  /** Starts a sign-in for [cluster] in place of the one that runs. */
  @Synchronized
  fun start(cluster: String, config: OidcConfig, way: SignInWay) {
    job?.cancel()
    val entry = entry(cluster, config)
    _running.value = RunningSignIn(cluster, SignInState.Starting)
    job =
      scope.launch {
        SignIn(entry.session, entry.issuer, returnTo).run(way).collect { state ->
          _running.value = RunningSignIn(cluster, state)
          if (state is SignInState.Done) onSignedIn(cluster)
        }
      }
  }

  /** Ends the sign-in that runs, or clears the outcome of the last one. */
  @Synchronized
  fun stop() {
    job?.cancel()
    job = null
    _running.value = null
  }

  fun forget(clusters: Collection<String>) {
    if (_running.value?.cluster in clusters) stop()
    clusters.forEach { entries.remove(it) }
  }
}
