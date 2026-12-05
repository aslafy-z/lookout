package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ExecEvent
import casa.nerds.lookout.kube.ExecStatus
import casa.nerds.lookout.kube.KubeExec
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A container a shell opens in. */
data class ExecTarget(val namespace: String, val pod: String, val container: String)

/** What one line run in a session gives back. */
sealed interface ShellEvent {
  data class Line(val text: String, val stderr: Boolean) : ShellEvent

  /** The last event of a line: its [exit] code, or in [problem] why it has none. */
  data class End(val exit: Int?, val problem: String? = null) : ShellEvent
}

/** Opens the shell sessions of one cluster: each passes the [gate] and leaves a record in the [journal]. */
class ExecSessions(
  private val cluster: String,
  private val gate: WriteGate,
  private val journal: ExecJournal,
  private val exec: suspend () -> KubeExec,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  /** A line-mode session in [target], where every line runs as `shell + line`. [node] names the node when [target] is a node shell pod. Refused on a read-only cluster. */
  suspend fun open(target: ExecTarget, shell: List<String>, node: String? = null): ExecSession {
    gate.check()
    val record = ExecRecord(UUID.randomUUID().toString(), clock(), cluster, target.namespace, target.pod, target.container, shell, ExecRecord.MODE_LINE, node = node)
    journal.put(record)
    return ExecSession(record, gate, journal, exec, clock)
  }

  /** A terminal session in [target] running [argv], which connects when its events are collected. [node] names the node when [target] is a node shell pod. Refused on a read-only cluster. */
  suspend fun terminal(target: ExecTarget, argv: List<String>, node: String? = null): TerminalSession {
    gate.check()
    val tty = exec().tty(target.namespace, target.pod, target.container, argv)
    val record = ExecRecord(UUID.randomUUID().toString(), clock(), cluster, target.namespace, target.pod, target.container, argv, ExecRecord.MODE_TERMINAL, node = node)
    journal.put(record)
    return TerminalSession(record, gate, journal, tty, clock)
  }
}

/**
 * A line-mode shell session: each line is a command of its own, with no terminal and no stdin,
 * so nothing carries over from one line to the next. The session's record follows it: every
 * line that reached the cluster, how it ended, and how long the session lasted.
 */
class ExecSession internal constructor(
  private var record: ExecRecord,
  private val gate: WriteGate,
  private val journal: ExecJournal,
  private val exec: suspend () -> KubeExec,
  private val clock: () -> Long,
) {
  private val noting = Mutex()

  /**
   * Runs [line] and gives its output line by line, then how it ended. A refused upgrade or a
   * dropped connection ends it with a problem; only the read-only gate throws, before anything is sent. Cancelling the
   * collection closes the connection, and the line is recorded as stopped.
   */
  fun run(line: String): Flow<ShellEvent> = flow {
    gate.check()
    val out = LineBuffer()
    val err = LineBuffer()
    var end: ShellEvent.End? = null
    val kube =
      try {
        exec()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        emit(ShellEvent.End(null, e.message ?: e::class.simpleName))
        return@flow
      }
    try {
      kube
        .run(record.namespace, record.pod, record.container, record.argv + line)
        .catch { end = ShellEvent.End(null, it.message ?: it::class.simpleName) }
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
    } finally {
      // Still without an end here, the collection was cancelled: the person stopped the line.
      val ended = end
      withContext(NonCancellable) { note(ExecCommand(line, ended?.exit, if (ended == null) STOPPED else ended.problem)) }
    }
    out.rest()?.let { emit(ShellEvent.Line(it, stderr = false)) }
    err.rest()?.let { emit(ShellEvent.Line(it, stderr = true)) }
    end?.let { emit(it) }
  }

  /** Ends the session's record; [drop] says why when it was not the person closing it. */
  suspend fun close(drop: String? = null) = noting.withLock { store(record.copy(drop = drop)) }

  private suspend fun note(command: ExecCommand) = noting.withLock { store(record.copy(commands = record.commands + command)) }

  private suspend fun store(next: ExecRecord) {
    record = next.copy(durationMs = clock() - next.startedAt)
    journal.put(record)
  }

  companion object {
    const val STOPPED = "stopped"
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
