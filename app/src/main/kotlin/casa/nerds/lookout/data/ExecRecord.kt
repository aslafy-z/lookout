package casa.nerds.lookout.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** One line run in a line-mode session: its exit code, or in [drop] why it has none (stopped, dropped, never started). */
@Serializable data class ExecCommand(val line: String, val exit: Int? = null, val drop: String? = null)

/** What a Talos debug session ran: the [image] of its container on the machine and the [profile] it had (`PRIVILEGED`, `HOST_NS`). */
@Serializable data class TalosDebugNote(val image: String, val profile: String)

/**
 * What is kept of one shell session: who opened it where, with which command, for how long, and
 * in line mode each line with its exit code. Never what was typed into a terminal, and never
 * any output. A change asked of a Talos machine ([MODE_TALOS_CALL]) is kept the same way: the
 * machine in [node], the call and its request fields in [argv], the gRPC status in [exit].
 */
@Serializable
data class ExecRecord(
  val id: String,
  /** Epoch milliseconds of the connect. */
  val startedAt: Long,
  val cluster: String,
  val namespace: String,
  val pod: String,
  val container: String,
  val argv: List<String>,
  val mode: String,
  val durationMs: Long = 0,
  /** The exit code of the session's own process: the shell of a terminal session. A line-mode session has none, each of its [commands] has one. */
  val exit: Int? = null,
  /** Why the session ended other than by being closed. */
  val drop: String? = null,
  /** The lines of a line-mode session; always empty for a terminal session. */
  val commands: List<ExecCommand> = emptyList(),
  /** The node the shell is on, when [pod] is a node shell pod: a shell on the machine itself. */
  val node: String? = null,
  /** Set when the session is a Talos debug container on the machine [node]: it has no namespace, pod or container. */
  val talosDebug: TalosDebugNote? = null,
) {
  companion object {
    const val MODE_LINE = "line"
    const val MODE_TERMINAL = "terminal"

    /** Not a session: one call that changes a Talos machine (a service restart, a reboot, etcd leadership handed over). */
    const val MODE_TALOS_CALL = "talos-call"
  }
}

/** The session records of one cluster, oldest first, read with [load] and stored whole with [save]. */
class ExecJournal(private val load: suspend () -> List<ExecRecord>, private val save: suspend (List<ExecRecord>) -> Unit) {
  private val mutex = Mutex()
  private var records: List<ExecRecord>? = null

  suspend fun all(): List<ExecRecord> = mutex.withLock { current() }

  /** Adds [record], or replaces the one of the same session. */
  suspend fun put(record: ExecRecord) =
    mutex.withLock {
      val next = keep(current(), record)
      records = next
      save(next)
    }

  private suspend fun current(): List<ExecRecord> = records ?: load().also { records = it }

  companion object {
    const val CAP = 200

    /** [records] with [record] in the place of its session or at the end, without the oldest ones past [cap]. */
    fun keep(records: List<ExecRecord>, record: ExecRecord, cap: Int = CAP): List<ExecRecord> {
      val known = records.indexOfFirst { it.id == record.id }
      val next = if (known < 0) records + record else records.toMutableList().also { it[known] = record }
      return next.takeLast(cap)
    }
  }
}
