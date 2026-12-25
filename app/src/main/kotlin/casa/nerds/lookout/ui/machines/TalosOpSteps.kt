package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Confirmed
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.TalosUnanswered
import casa.nerds.lookout.talos.QuorumVerdict
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.UnlockException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What a call to a machine needs of the phone, of the cluster and of the machine. */
internal interface TalosOpDoors {
  /** The device unlock; throws when it is not given. */
  suspend fun unlock(): Proof

  /** Runs [operation] as the one operation [proof] confirms. */
  suspend fun confirmed(proof: Proof, operation: suspend (Confirmed) -> Unit)

  /** Fails, with why, when the call would reach another machine. */
  suspend fun check()

  /** Drains the node, the pods [again] asked once more; whether every pod it was to evict is gone. */
  suspend fun drain(withBare: Boolean, proof: Confirmed, again: List<String>): Boolean

  /** What the call does to etcd, read now; a read that fails refuses. */
  suspend fun quorum(): QuorumVerdict

  /** Sends the call and gives what the machine answered. */
  suspend fun send(proof: Confirmed): Txt
}

/**
 * How far a call to a machine is. [error] is what kept it from being sent, [failure] the same
 * when a failure stopped the attempt; [stopped] tells that the person did. [drainStarted] stays
 * true from one attempt to the next: the node may be partly drained. [unanswered] tells that the
 * call went out and that its answer was lost: it is not to be sent again from here.
 */
internal data class TalosOpState(
  val verdict: QuorumVerdict? = null,
  val unlocking: Boolean = false,
  val drainStarted: Boolean = false,
  val sending: Boolean = false,
  val result: Txt? = null,
  val error: Txt? = null,
  val failure: Txt? = null,
  val stopped: Boolean = false,
  val unanswered: Boolean = false,
) {
  /** Whether the machine took the call: its sheet closes then, and the page tells the [result]. */
  val taken: Boolean
    get() = result != null && !sending
}

/** Whether the call may go on, [allDown] when the person accepted that the whole cluster stops. */
internal fun QuorumVerdict.lets(allDown: Boolean): Boolean =
  when (this) {
    is QuorumVerdict.Safe, is QuorumVerdict.NoMargin -> true
    is QuorumVerdict.WholeCluster -> allDown
    is QuorumVerdict.Refused -> false
  }

/**
 * The order of a call to a machine: the unlock, one for the whole attempt; then, with a drain,
 * the check of the machine and the drain, which has to end whole; then, when [guarded], etcd
 * counted again, as the drain may have taken minutes; then the call.
 */
internal class TalosOpSteps(private val doors: TalosOpDoors, private val guarded: Boolean) {
  private val _state = MutableStateFlow(TalosOpState())
  val state: StateFlow<TalosOpState> = _state.asStateFlow()

  /** Reads what the call does to etcd ahead of any attempt, for the person to decide on. */
  suspend fun readQuorum() {
    if (!guarded) return
    val verdict = doors.quorum()
    _state.update { it.copy(verdict = verdict) }
  }

  /** Shows [e], which kept the plan of the drain from being checked. */
  fun tell(e: Exception) = _state.update { it.copy(error = e.txt()) }

  /** One attempt. An unlock that is not given leaves how the last one ended as it was. */
  suspend fun run(drainFirst: Boolean, withBare: Boolean, allDown: Boolean, again: List<String> = emptyList()) {
    try {
      _state.update { it.copy(unlocking = true) }
      val proof = doors.unlock()
      _state.update { it.copy(unlocking = false, error = null, failure = null, stopped = false) }
      doors.confirmed(proof) { confirmed ->
        if (drainFirst) {
          // A node is not emptied for a call that would reach another machine.
          doors.check()
          _state.update { it.copy(drainStarted = true) }
          if (!doors.drain(withBare, confirmed, again)) {
            _state.update { it.copy(error = txt(R.string.talos_op_drain_incomplete)) }
            return@confirmed
          }
        }
        if (guarded) {
          val now = doors.quorum()
          _state.update { it.copy(verdict = now) }
          if (!now.lets(allDown)) {
            _state.update { it.copy(error = txt(R.string.talos_op_quorum_changed)) }
            return@confirmed
          }
        }
        _state.update { it.copy(sending = true) }
        val answer = doors.send(confirmed)
        _state.update { it.copy(result = answer) }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: UnlockException) {
      // After a drain, the sheet still tells how it ended and that the call was not sent.
      _state.update { if (it.drainStarted) it else it.copy(error = e.txt()) }
    } catch (e: TalosUnanswered) {
      _state.update { it.copy(error = e.txt(), failure = e.txt(), unanswered = true) }
    } catch (e: Exception) {
      _state.update { it.copy(error = e.txt(), failure = e.txt()) }
    } finally {
      _state.update { it.copy(unlocking = false, sending = false) }
    }
  }

  /** Whether a Stop may end the attempt under way, told as stopped then: not while it waits for its unlock, nor once the call is on its way. */
  fun stop(): Boolean {
    val now = _state.value
    if (now.unlocking || now.sending) return false
    _state.update { it.copy(stopped = true) }
    return true
  }
}
