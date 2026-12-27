package casa.nerds.lookout.data

import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.KubeClient
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import java.net.NoRouteToHostException
import java.net.ConnectException
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import okhttp3.HttpUrl
import okhttp3.Interceptor

/** Whether a cluster can be reached now. */
sealed interface ReachState {
  data object Reachable : ReachState

  /** The phone has no network. */
  data object DeviceOffline : ReachState

  /** The phone has a network, and the last call to the API server failed on the way ([failure]). */
  data class Unreachable(val failure: ReadFailure) : ReachState
}

/**
 * Whether a cluster's API server can be reached now, from two signals that each move at once:
 * [device], the phone's network as the system tells it (on a network lost or found, not after a
 * read timed out), and the last call to the API server, which every request of the cluster
 * reports ([interceptor]): any answer is the server reached, a failure on the way
 * ([FailureKind.cutsOff]) is the server unreachable. A network found again forgets the last
 * failure, so what needs the cluster is offered again at once; the reads made then tell again
 * if the server still does not answer.
 */
class Reach(private val device: StateFlow<Boolean>, private val scope: CoroutineScope) {
  private val api = MutableStateFlow<ReadFailure?>(null)

  private val _suspects = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

  private val _answers = AtomicLong()

  /** How many answers the API server gave so far: a call that saw this move since it started knows the server answers. */
  val answers: Long
    get() = _answers.get()

  /**
   * A call on a connection already open is slow to answer ([SLOW_MS]) or got no answer in time:
   * the server may be gone with the connection still up (HTTP/2 keeps one), which no connect
   * failure would tell. Whoever collects this asks the server on a fresh connection, whose
   * outcome decides.
   */
  val suspects: Flow<Unit> = _suspects

  val state: StateFlow<ReachState> = combine(device, api, ::reach).stateIn(scope, SharingStarted.Eagerly, reach(device.value, api.value))

  /** An answer of the API server, whatever its status. */
  fun answered() {
    _answers.incrementAndGet()
    api.value = null
  }

  /** A call that failed with [failure]: the server is unreachable when the way to it failed. */
  fun failed(failure: ReadFailure) {
    if (failure.kind.cutsOff) api.value = failure
  }

  /** The phone found a network again: the last failure on the way is forgotten. */
  fun networkBack() {
    api.value = null
  }

  /**
   * Reports every call of a client to this: an answer, or a failure to connect put in its kind
   * by [diagnose]. A call that connected and then waited (a proxied service that hangs, a slow
   * log) says nothing of the way to the server, nor does a cancelled one.
   */
  fun interceptor(diagnose: (Throwable) -> ReadFailure): Interceptor = Interceptor { chain ->
    // A probe's own wait is the ask: it never asks for another.
    val told = tells(chain.request().url) && chain.request().tag(KubeClient.Probe::class.java) == null
    val since = answers
    // Only slow, while other calls are answered, says nothing: a fresh look is asked for when none was since this one started.
    val suspect = { if (answers == since) _suspects.tryEmit(Unit) }
    // A call of the API server itself that waits long for its answer asks for a fresh look meanwhile.
    val slow = if (told) scope.launch { delay(SLOW_MS); suspect() } else null
    try {
      chain.proceed(chain.request()).also { answered() }
    } catch (e: IOException) {
      if (!chain.call().isCanceled()) {
        if (connectFailed(e)) failed(diagnose(e)) else if (e is SocketTimeoutException && told) suspect()
      }
      throw e
    } finally {
      slow?.cancel()
    }
  }

  companion object {
    /** How long a call of the API server waits for its answer before a fresh look is asked for ([suspects]). */
    const val SLOW_MS = 8_000L

    /**
     * Whether a call to [url] being slow says something of the API server: not one to a service
     * behind its proxy, which may hang by itself, nor a watch or a followed log, which wait by design.
     */
    fun tells(url: HttpUrl): Boolean = "/proxy/" !in url.encodedPath && url.queryParameter("watch") != "true" && url.queryParameter("follow") != "true"

    /** Whether [e] failed before the server was reached: no address, nothing listening, no route, or no connection in time. */
    fun connectFailed(e: Throwable): Boolean =
      generateSequence(e) { it.cause }.take(8).any {
        it is UnknownHostException || it is ConnectException || it is NoRouteToHostException || (it is SocketTimeoutException && it.message.orEmpty().contains("connect", ignoreCase = true))
      }

    fun reach(device: Boolean, api: ReadFailure?): ReachState =
      when {
        !device -> ReachState.DeviceOffline
        api != null -> ReachState.Unreachable(api)
        else -> ReachState.Reachable
      }
  }
}

/**
 * Asks an API server that does not answer whether it answers again with [probe], only while
 * [active] (a screen of the app shows its cluster): first after [first] ms, then each wait twice
 * the last, up to [most]. A server that answers, a screen that goes, stop it.
 */
fun CoroutineScope.probeWhileUnreachable(reach: Reach, active: Flow<Boolean>, first: Long, most: Long, probe: suspend () -> Unit): Job =
  launch {
    combine(reach.state.map { it is ReachState.Unreachable }.distinctUntilChanged(), active.distinctUntilChanged()) { cut, shown -> cut && shown }
      .distinctUntilChanged()
      .collectLatest { asking ->
        var wait = first
        while (asking) {
          delay(wait)
          try {
            probe()
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            // Its failure, if one of the way, is what the client's interceptor told.
          }
          wait = (wait * 2).coerceAtMost(most)
        }
      }
  }

/**
 * The networks the phone finds after the first one: the same again once it was [online] no more,
 * or another ([network]), as a VPN turned on over the network it had.
 */
fun <T : Any> networksFound(network: Flow<T?>, online: Flow<Boolean>): Flow<T> =
  combine(network, online) { now, up -> now.takeIf { up } }.distinctUntilChanged().drop(1).filterNotNull()

/**
 * A network found again: [reach] forgets its last failure and [retry] marks what failed to be
 * read again where shown. Only a cluster [active] (shown by a started screen) also listens to its
 * events again ([relist]) and asks its server ([probe]): none is asked in the background.
 */
fun CoroutineScope.networkBack(reach: Reach, active: Boolean, retry: () -> Unit, relist: suspend () -> Unit, probe: suspend () -> Unit) {
  reach.networkBack()
  retry()
  if (!active) return
  launch { val _ = runCatching { relist() } }
  launch { val _ = runCatching { probe() } }
}

/** Why the actions that need a cluster (changes, shells, forwards, new logs) are off now; null when they are on. */
enum class ActionsOff {
  /** The cluster is set read-only, or is the demo. */
  READ_ONLY,

  /** The phone has no network. */
  OFFLINE,

  /** The API server does not answer. */
  UNREACHABLE,

  /** The credentials may only read here. */
  CREDENTIALS,
}

/** The namespaces credentials with [access] are held to, when they are few enough ([HELD_TO]) to ask what each allows; null when they read them all, or when none is known. */
fun heldTo(access: AccessView): List<String>? = access.namespaces.takeIf { !access.everyNamespace && it.size in 1..HELD_TO }

private const val HELD_TO = 10

/**
 * The one rule that turns the actions of a page off, before a tap could start one that fails:
 * a phone offline, an API server that does not answer, credentials that may only read there
 * (not [mayWrite]), or a cluster set read-only, told in that order: what turning read-only off
 * cannot fix comes first, so a read-only cluster offline says it is offline. A [talos] action goes
 * through the Talos API, which may answer while the API server does not and has roles of its own:
 * only offline and read-only turn it off.
 */
fun actionsOff(readOnly: Boolean, reach: ReachState, talos: Boolean = false, mayWrite: Boolean = true): ActionsOff? =
  when {
    reach is ReachState.DeviceOffline -> ActionsOff.OFFLINE
    reach is ReachState.Unreachable && !talos -> ActionsOff.UNREACHABLE
    !mayWrite && !talos -> ActionsOff.CREDENTIALS
    readOnly -> ActionsOff.READ_ONLY
    else -> null
  }

/**
 * Why Logs is off now, from the [reach] alone: the read-only switch keeps no read from a cluster.
 * Offline, or while its API server does not answer, only a log whose lines the app holds ([held],
 * asked only then) opens. Null while it opens.
 */
fun logsOff(reach: ReachState, held: () -> Boolean): ActionsOff? = actionsOff(readOnly = false, reach)?.takeUnless { held() }

/**
 * What turns off a read through the Talos API that changes nothing on the cluster (a machine's
 * kernel log and files, a file's download, an etcd snapshot): only a phone offline. The
 * read-only switch keeps a cluster from being changed, and these change nothing; what some of
 * them carry, credentials or a whole etcd database, waits for the device unlock instead.
 */
fun talosReadOff(reach: ReachState): ActionsOff? = if (reach is ReachState.DeviceOffline) ActionsOff.OFFLINE else null
