package casa.nerds.lookout.cloud

import casa.nerds.lookout.oidc.RunningSignIn
import casa.nerds.lookout.oidc.SignInState
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The cloud sessions of the stored clusters, one per cluster and plugin, and the one cloud
 * sign-in that may run at a time. A sign-in runs on [scope], so it goes on while the app is
 * behind the browser.
 */
class CloudSignIns(
  private val scope: CoroutineScope,
  private val store: (String) -> CredentialStore,
  private val clients: CloudClients,
  private val returnTo: String,
  private val onSignedIn: (String) -> Unit,
) {
  private class Entry(val session: CloudSession, val minter: CloudMinter)

  private val entries = ConcurrentHashMap<String, Entry>()

  private val _running = MutableStateFlow<RunningSignIn?>(null)
  val running: StateFlow<RunningSignIn?> = _running.asStateFlow()
  private var job: Job? = null

  /** The session of [cluster]; a kubeconfig imported again with another plugin gets a new one. Reads the stored credentials, so off the main thread. */
  fun session(cluster: String, plugin: CloudPlugin): CloudSession = entry(cluster, plugin).session.also { it.load() }

  private fun entry(cluster: String, plugin: CloudPlugin): Entry =
    entries.compute(cluster) { _, old ->
      old?.takeIf { it.session.plugin == plugin } ?: CloudMinter(plugin, clients).let { minter -> Entry(CloudSession(plugin, minter, store(cluster)), minter) }
    }!!

  /**
   * The cluster other than [asking] that has the session of an MFA code of [mfa] with the most
   * time left, and its credentials; null when none has over [SPARE] at [now]. Of the clusters
   * whose [session] was read.
   */
  fun opened(mfa: MfaUser, asking: String, now: Long = System.currentTimeMillis() / 1000): Pair<String, CloudCredentials.AwsKeys>? =
    entries.entries
      .filter { it.key != asking }
      .mapNotNull { (cluster, entry) -> (entry.session.method as? CloudCredentials.AwsKeys)?.takeIf { it.mfa == mfa && (it.expiresAt ?: 0) - now > SPARE }?.let { cluster to it } }
      .maxByOrNull { (_, credentials) -> credentials.expiresAt ?: 0 }

  /** Starts a sign-in for [cluster] with what the person entered, in place of the one that runs. */
  @Synchronized
  fun start(cluster: String, plugin: CloudPlugin, input: CloudInput) {
    job?.cancel()
    val entry = entry(cluster, plugin)
    _running.value = RunningSignIn(cluster, SignInState.Starting)
    job =
      scope.launch {
        CloudSignIn(entry.session, entry.minter, clients, returnTo, opened = { opened(it, cluster)?.second }).run(input).collect { state ->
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
    clusters.forEach { entries.remove(it)?.session?.remove() }
  }

  companion object {
    /** A session with less than this left, in seconds, is not worth keeping for another cluster: a new code gives 12 hours. */
    const val SPARE = 1800L
  }
}
