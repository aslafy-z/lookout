package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.kube.ExecEvent
import casa.nerds.lookout.kube.ExecStatus
import casa.nerds.lookout.kube.Tty
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

/** What a terminal session gives back. */
sealed interface TerminalEvent {
  /** Bytes for the terminal emulator, escape sequences included. */
  class Output(val bytes: ByteArray) : TerminalEvent

  /** The last event: the [exit] code of the session's command, or in [problem] why it has none. */
  data class End(val exit: Int?, val problem: String? = null) : TerminalEvent
}

/**
 * A shell in a terminal of its own: one command that lives as long as the session, fed what the
 * person types. Nothing of it is stored.
 */
class TerminalSession internal constructor(private val gate: WriteGate, private val covered: () -> Boolean, private val tty: Tty, private val ended: () -> Unit = {}) {
  /**
   * Connects when collected, once, and gives what the terminal prints, then how the command
   * ended. A refused upgrade or a dropped connection ends it with a problem. Cancelling the
   * collection closes the connection. Once the connection is over, however it ended, the
   * session tells its owner.
   */
  val events: Flow<TerminalEvent> = flow {
    var end = TerminalEvent.End(null, CLOSED)
    try {
      tty.events
        .catch { end = TerminalEvent.End(null, it.message ?: it::class.simpleName) }
        .collect { event ->
          when (event) {
            is ExecEvent.Output -> emit(TerminalEvent.Output(event.bytes))
            is ExecEvent.Exit ->
              end =
                when (val status = event.status) {
                  ExecStatus.Success -> TerminalEvent.End(0)
                  is ExecStatus.Exit -> TerminalEvent.End(status.code)
                  is ExecStatus.Failure -> TerminalEvent.End(null, status.message)
                }
          }
        }
    } finally {
      ended()
    }
    emit(end)
  }

  /**
   * Sends what was typed; false when no connection is open to take it. Throws on a cluster
   * turned read-only since the session opened, or once its shell window closed, before
   * anything is sent.
   */
  fun write(bytes: ByteArray): Boolean {
    gate.check()
    if (!covered()) throw NotUnlockedException()
    return tty.write(bytes)
  }

  /** The size of the screen the terminal is shown on, sent now or once connected. */
  fun resize(columns: Int, rows: Int) = tty.resize(columns, rows)

  /**
   * Ends a session whose command has not ended by itself: the shell is hung up as closing a
   * terminal window would. Cancel the collection of [events] after this, not before.
   */
  suspend fun close() = tty.hangUp()

  private companion object {
    val CLOSED: String
      get() = Words.say(txt(R.string.exec_closed_early))
  }
}
