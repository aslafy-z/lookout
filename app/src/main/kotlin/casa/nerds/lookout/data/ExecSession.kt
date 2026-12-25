package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ExecEvent
import casa.nerds.lookout.kube.ExecStatus
import casa.nerds.lookout.kube.KubeExec
import casa.nerds.lookout.kube.KubeletWay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

/** A container a shell opens in. */
data class ExecTarget(val namespace: String, val pod: String, val container: String)

/** What one line run in a session gives back. */
sealed interface ShellEvent {
  data class Line(val text: String, val stderr: Boolean) : ShellEvent

  /** The last event of a line: its [exit] code, or in [problem] why it has none. */
  data class End(val exit: Int?, val problem: String? = null) : ShellEvent
}

/**
 * Opens the shell sessions of one cluster: each passes the [gate], and only in a container
 * whose shell window the device unlock opened ([covers]). Nothing of a session is stored.
 */
class ExecSessions(private val gate: WriteGate, private val covers: (ExecTarget) -> Boolean, private val exec: suspend () -> KubeExec) {
  /** A line-mode session in [target], where every line runs as `shell + line`. Refused on a read-only cluster or outside an open shell window. */
  fun open(target: ExecTarget, shell: List<String>): ExecSession {
    pass(gate, covers, target)
    return ExecSession(target, shell, gate, covers, exec)
  }

  /** A terminal session in [target] running [argv], which connects when its events are collected. Refused on a read-only cluster or outside an open shell window. */
  suspend fun terminal(target: ExecTarget, argv: List<String>): TerminalSession {
    pass(gate, covers, target)
    return TerminalSession(gate, { covers(target) }, exec().tty(target.namespace, target.pod, target.container, argv))
  }
}

/** Refuses a shell in [target] on a read-only cluster, then outside an open shell window. */
internal fun pass(gate: WriteGate, covers: (ExecTarget) -> Boolean, target: ExecTarget) {
  gate.check()
  if (!covers(target)) throw NotUnlockedException()
}

/**
 * A line-mode shell session: each line is a command of its own, with no terminal and no stdin,
 * so nothing carries over from one line to the next.
 */
class ExecSession internal constructor(
  private val target: ExecTarget,
  private val shell: List<String>,
  private val gate: WriteGate,
  private val covers: (ExecTarget) -> Boolean,
  private val exec: suspend () -> KubeExec,
) {
  /**
   * Runs [line] and gives its output line by line, then how it ended. A refused upgrade or a
   * dropped connection ends it with a problem; only the read-only gate and a closed shell
   * window throw, before anything is sent. Cancelling the collection closes the connection.
   */
  fun run(line: String): Flow<ShellEvent> = flow {
    pass(gate, covers, target)
    val out = LineBuffer()
    val err = LineBuffer()
    var end: ShellEvent.End? = null
    val kube =
      try {
        exec()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        emit(ShellEvent.End(null, KubeletWay.told(e.message) ?: e::class.simpleName))
        return@flow
      }
    kube
      .run(target.namespace, target.pod, target.container, shell + line)
      .catch { end = ShellEvent.End(null, KubeletWay.told(it.message) ?: it::class.simpleName) }
      .collect { event ->
        when (event) {
          is ExecEvent.Output -> (if (event.stderr) err else out).feed(event.bytes).forEach { emit(ShellEvent.Line(it, event.stderr)) }
          is ExecEvent.Exit ->
            end =
              when (val status = event.status) {
                ExecStatus.Success -> ShellEvent.End(0)
                is ExecStatus.Exit -> ShellEvent.End(status.code)
                is ExecStatus.Failure -> ShellEvent.End(null, status.message)
              }
        }
      }
    out.rest()?.let { emit(ShellEvent.Line(it, stderr = false)) }
    err.rest()?.let { emit(ShellEvent.Line(it, stderr = true)) }
    end?.let { emit(it) }
  }
}

/** Cuts a stream of bytes into text lines; a line is decoded whole, so a character split across two reads stays intact. */
class LineBuffer {
  private var pending = ByteArray(0)

  /** The lines [bytes] complete. A line longer than [MAX_LINE] bytes is cut there. */
  fun feed(bytes: ByteArray): List<String> {
    val all = pending + bytes
    val lines = mutableListOf<String>()
    var start = 0
    for (i in all.indices) {
      if (all[i] == NEWLINE || i - start >= MAX_LINE) {
        lines += text(all, start, i)
        start = if (all[i] == NEWLINE) i + 1 else i
      }
    }
    pending = all.copyOfRange(start, all.size)
    return lines
  }

  /** What came after the last newline, once the stream is over. */
  fun rest(): String? = pending.takeIf { it.isNotEmpty() }?.let { text(it, 0, it.size) }.also { pending = ByteArray(0) }

  private fun text(bytes: ByteArray, from: Int, to: Int): String = String(bytes, from, to - from, Charsets.UTF_8).removeSuffix("\r")

  private companion object {
    const val NEWLINE = '\n'.code.toByte()
    const val MAX_LINE = 8192
  }
}
