package casa.nerds.lookout.data

import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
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
class Reach(private val device: StateFlow<Boolean>, scope: CoroutineScope) {
  private val api = MutableStateFlow<ReadFailure?>(null)

  val state: StateFlow<ReachState> = combine(device, api, ::reach).stateIn(scope, SharingStarted.Eagerly, reach(device.value, api.value))

  /** An answer of the API server, whatever its status. */
  fun answered() {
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

  /** Reports every call of a client to this: an answer, or a failure put in its kind by [diagnose]. A cancelled call tells nothing. */
  fun interceptor(diagnose: (Throwable) -> ReadFailure): Interceptor = Interceptor { chain ->
    try {
      chain.proceed(chain.request()).also { answered() }
    } catch (e: IOException) {
      if (!chain.call().isCanceled()) failed(diagnose(e))
      throw e
    }
  }

  companion object {
    fun reach(device: Boolean, api: ReadFailure?): ReachState =
      when {
        !device -> ReachState.DeviceOffline
        api != null -> ReachState.Unreachable(api)
        else -> ReachState.Reachable
      }
  }
}

/** Why the actions that need a cluster (changes, shells, forwards, new logs) are off now; null when they are on. */
enum class ActionsOff {
  /** The cluster is set read-only, or is the demo. */
  READ_ONLY,

  /** The phone has no network. */
  OFFLINE,

  /** The API server does not answer. */
  UNREACHABLE,
}

/**
 * The one rule that turns the actions of a page off, before a tap could start one that fails:
 * a cluster set read-only, a phone offline, or an API server that does not answer. A [talos]
 * action goes through the Talos API, which may answer while the API server does not: only the
 * first two turn it off.
 */
fun actionsOff(readOnly: Boolean, reach: ReachState, talos: Boolean = false): ActionsOff? =
  when {
    readOnly -> ActionsOff.READ_ONLY
    reach is ReachState.DeviceOffline -> ActionsOff.OFFLINE
    reach is ReachState.Unreachable && !talos -> ActionsOff.UNREACHABLE
    else -> null
  }
