package casa.nerds.lookout.ui.shell

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ExecSession
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.data.ShellEvent
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.data.Unlocked
import casa.nerds.lookout.data.batched
import casa.nerds.lookout.kube.KubeletWay
import casa.nerds.lookout.navigation.ShellKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShellLine(val text: String, val stderr: Boolean)

/** How a line ended: with an [exit] code, [stopped] by the person, or with a [problem] and no code. */
data class ShellEnd(val exit: Int?, val problem: String?, val stopped: Boolean, val durationMs: Long)

/** One line run and what it printed; [cut] counts the lines of it dropped to keep the screen within its cap. */
data class ShellBlock(val id: Int, val command: String, val lines: List<ShellLine> = emptyList(), val cut: Int = 0, val end: ShellEnd? = null)

object ShellBlocks {
  const val MAX_LINES = 2000

  /** [blocks] with [lines] added to block [id]. Past [max] lines in all, the oldest go, counted in their block. */
  fun append(blocks: List<ShellBlock>, id: Int, lines: List<ShellLine>, max: Int = MAX_LINES): List<ShellBlock> {
    val next = blocks.map { if (it.id == id) it.copy(lines = it.lines + lines) else it }
    var over = next.sumOf { it.lines.size } - max
    if (over <= 0) return next
    return next.map { block ->
      val drop = minOf(over, block.lines.size)
      over -= drop
      if (drop == 0) block else block.copy(lines = block.lines.drop(drop), cut = block.cut + drop)
    }
  }

  /** How long a line took, as short as it reads: `120 ms`, `3.2 s`, `2 min 5 s`. */
  fun duration(ms: Long): String =
    when {
      ms < 1000 -> "$ms ms"
      ms < 60_000 -> "${ms / 1000}.${ms % 1000 / 100} s"
      else -> "${ms / 60_000} min ${ms % 60_000 / 1000} s"
    }
}

data class ShellUiState(
  /** The context name of the cluster the shell is in. */
  val cluster: String,
  /** Whether this container's shell is unlocked; commands run only while it is. */
  val unlocked: Boolean,
  /** The container the lines run in: the one the screen opened for, or the debug container added next to it. */
  val container: String,
  /** What each line is the last argument of. */
  val shell: List<String>,
  val blocks: List<ShellBlock> = emptyList(),
  val running: Boolean = false,
  /** Whether the last line could not start because the container's image has no such shell. */
  val noShell: Boolean = false,
)

/**
 * A line-mode shell in one container of the cluster selected when the screen opened. What the
 * lines print lives here only, in memory, until the screen closes.
 */
class ShellViewModel(private val app: LookoutApplication, private val key: ShellKey) : ViewModel() {
  /** The cluster the shell is in: the one in use when the screen opened. */
  val cluster = app.clusters.selected.value
  private var place = cluster?.let { ShellPlace(it.key, ExecTarget(key.namespace, key.pod, key.container)) }
  private var shell = key.shell

  private val _state = MutableStateFlow(ShellUiState(cluster?.let(app.clusters::nameOf).orEmpty(), unlocked = place?.let(app.shell::covers) == true, container = key.container, shell = key.shell))
  val state: StateFlow<ShellUiState> = _state.asStateFlow()

  private var session: ExecSession? = null
  private var running: Job? = null
  private var nextId = 0

  init {
    viewModelScope.launch {
      app.shell.open.collect { open ->
        val unlocked = place != null && open == place
        if (!unlocked) {
          running?.cancel()
          session = null
        }
        _state.update { it.copy(unlocked = unlocked) }
      }
    }
    // The window ends by itself only when asked: this asks while the screen is open.
    viewModelScope.launch {
      while (true) {
        delay(TICK_MS)
        app.shell.expire()
      }
    }
  }

  /** The owner confirmed again on this screen: [proof] opens the shell window of its container. */
  suspend fun unlock(proof: Unlocked) {
    val at = place ?: return
    app.data(cluster ?: return).unlockShell(at.target, proof)
  }

  /**
   * Moves this screen to the debug container [name] of the same pod, where the next lines run.
   * The debug container sheet opened its shell window, by adding it or with a new unlock.
   */
  fun useDebugContainer(name: String) {
    val from = place ?: return
    running?.cancel()
    session = null
    val next = from.copy(target = from.target.copy(container = name))
    place = next
    shell = PLAIN_SHELL
    _state.update { it.copy(unlocked = app.shell.covers(next), container = name, shell = PLAIN_SHELL, noShell = false) }
  }

  /** Runs the next lines with plain `sh` in the same container: its image lacks the shell asked for. */
  fun useSh() {
    session = null
    shell = PLAIN_SHELL
    _state.update { it.copy(shell = PLAIN_SHELL, noShell = false) }
  }

  fun run(line: String) {
    val at = place
    if (cluster == null || at == null || line.isBlank() || running?.isActive == true || !app.shell.covers(at)) return
    val argv = shell
    val id = nextId++
    val started = SystemClock.elapsedRealtime()
    fun end(exit: Int?, problem: String?, stopped: Boolean) = ShellEnd(exit, problem, stopped, SystemClock.elapsedRealtime() - started)
    _state.update { it.copy(blocks = it.blocks + ShellBlock(id, line), running = true) }
    app.shell.active()
    running =
      viewModelScope.launch {
        app.openShells.during(cluster.key, at.target.pod) {
          try {
            val open = session ?: app.data(cluster).exec(at.target, argv).also { session = it }
            open.run(line).batched(BATCH_MS).collect { events ->
              app.shell.active()
              val lines = events.filterIsInstance<ShellEvent.Line>().map { ShellLine(it.text, it.stderr) }
              val last = events.filterIsInstance<ShellEvent.End>().lastOrNull()
              _state.update { it.copy(blocks = ShellBlocks.append(it.blocks, id, lines)) }
              if (last != null) finish(id, end(last.exit, last.problem, stopped = false))
            }
          } catch (e: CancellationException) {
            finish(id, end(null, null, stopped = true))
            throw e
          } catch (e: Exception) {
            finish(id, end(null, KubeletWay.told(e.message) ?: e::class.simpleName, stopped = false))
          } finally {
            _state.update { it.copy(running = false) }
          }
        }
      }
  }

  /** Closes the connection of the line that runs. Nothing signals the command, which may run on in the container. */
  fun stop() {
    running?.cancel()
  }

  private fun finish(id: Int, end: ShellEnd) =
    _state.update { s -> s.copy(blocks = s.blocks.map { if (it.id == id && it.end == null) it.copy(end = end) else it }, noShell = NoShell.missing(end.problem)) }

  private companion object {
    const val BATCH_MS = 150L
    const val TICK_MS = 5_000L

    /** What each line runs with in a debug container, as its image is one Lookout chose for its shell, and where the shell asked for is missing. */
    val PLAIN_SHELL = ShellChoice.command(ShellChoice.PLAIN, terminal = false)
  }
}
