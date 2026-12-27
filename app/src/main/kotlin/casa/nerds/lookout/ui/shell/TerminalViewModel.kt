package casa.nerds.lookout.ui.shell

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.data.NotUnlockedException
import casa.nerds.lookout.data.ReadOnlyException
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.data.Unlocked
import casa.nerds.lookout.data.TerminalEvent
import casa.nerds.lookout.data.TerminalSession
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.store.StoredCluster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TerminalUiState(
  /** The context name of the cluster the shell is in. */
  val cluster: String,
  /** Whether this container's shell is unlocked; a session lives only while it is. */
  val unlocked: Boolean,
  /** The container the shell is in: the one the screen opened for, or the debug container added next to it. */
  val container: String,
  /** What runs in the terminal. */
  val shell: List<String>,
  /** Whether a session is open: typing reaches the container. */
  val live: Boolean = false,
  /** Whether the last session ended because the container's image has no such shell. */
  val noShell: Boolean = false,
)

/**
 * A terminal in one container of the cluster selected when the screen opened. The emulator and
 * its scrollback live here, in memory, until the screen closes; sessions come and go under it,
 * each ending with a line in the scrollback that says how.
 */
class TerminalViewModel(private val app: LookoutApplication, private val key: ShellKey) : ViewModel() {
  /** The cluster the shell is in: the one in use when the screen opened. */
  val cluster = app.clusters.selected.value
  private var place = cluster?.let { ShellPlace(it.key, ExecTarget(key.namespace, key.pod, key.container)) }
  private var shell = key.shell

  val terminal: Terminal = Terminals.create()

  private val _state = MutableStateFlow(TerminalUiState(cluster?.let(app.clusters::nameOf).orEmpty(), unlocked = place?.let(app.shell::covers) == true, container = key.container, shell = key.shell))
  val state: StateFlow<TerminalUiState> = _state.asStateFlow()

  private var session: TerminalSession? = null
  private var typed = false
  private var running: Job? = null
  private var size: Pair<Int, Int>? = null
  private var resizing: Job? = null
  private val altScreen = AltScreen()

  // Sessions run outside viewModelScope, which is cancelled before onCleared: a session the
  // screen leaves behind stays connected for the moment it takes to hang up its shell.
  private val sessions = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  init {
    terminal.onInput = ::send
    // The grid changes size at every frame while the keyboard slides: the command is told the
    // size it settles on, since a shell may print its prompt again at each change.
    terminal.onResize = { columns, rows ->
      size = columns to rows
      resizing?.cancel()
      resizing =
        viewModelScope.launch {
          delay(RESIZE_SETTLE_MS)
          session?.resize(columns, rows)
        }
    }
    viewModelScope.launch {
      app.shell.open.collect { open ->
        val unlocked = place != null && open == place
        if (!unlocked) stop(app.getString(R.string.shell_term_locked))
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
    connect()
  }

  /** The owner confirmed again on this screen: [proof] opens the shell window of its container. */
  suspend fun unlock(proof: Unlocked) {
    val at = place ?: return
    app.data(cluster ?: return).unlockShell(at.target, proof)
  }

  /**
   * Moves this screen to the debug container [name] of the same pod and opens a shell there.
   * The debug container sheet opened its shell window, by adding it or with a new unlock.
   */
  fun useDebugContainer(name: String) {
    val from = place ?: return
    stop(null)
    val next = from.copy(target = from.target.copy(container = name))
    place = next
    shell = PLAIN_SHELL
    _state.update { it.copy(unlocked = app.shell.covers(next), container = name, shell = PLAIN_SHELL, noShell = false) }
    connect()
  }

  /** Runs plain `sh` in the same container from here on: its image lacks what was asked for. */
  fun useSh() {
    shell = PLAIN_SHELL
    _state.update { it.copy(shell = PLAIN_SHELL, noShell = false) }
    connect()
  }

  /** Opens a new shell under the scrollback, unless one is open or the window is closed. */
  fun connect() {
    val at = place
    if (cluster == null || at == null || running?.isActive == true || !app.shell.covers(at)) return
    val argv = shell
    app.shell.active()
    typed = false
    _state.update { it.copy(live = true, noShell = false) }
    running = sessions.launch { app.openShells.during(cluster.key, key.talos?.machine ?: at.target.pod) { hold(cluster, at, argv) } }
  }

  /** Runs [argv] in a session of its own until it ends, and says under it how it did. */
  private suspend fun hold(cluster: StoredCluster, at: ShellPlace, argv: List<String>) {
    val started = SystemClock.elapsedRealtime()
    var open: TerminalSession? = null
    val end =
      try {
        val opened = key.talos?.let { app.data(cluster).talosDebug.terminal(it.run, it.machine, it.image) } ?: app.data(cluster).terminal(at.target, argv)
        open = opened
        session = opened
        size?.let { (columns, rows) -> opened.resize(columns, rows) }
        var last = TerminalEvent.End(null)
        opened.events.collect { event ->
          // A session stopped from this side is being hung up: what it still prints is not shown.
          if (session !== opened) return@collect
          when (event) {
            is TerminalEvent.Output -> {
              app.shell.active()
              withContext(Dispatchers.Default) {
                val fullScreen = altScreen.active
                altScreen.feed(event.bytes)
                terminal.feed(event.bytes)
                if (fullScreen && !altScreen.active) terminal.recolor()
              }
            }
            is TerminalEvent.End -> last = event
          }
        }
        last
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        TerminalEvent.End(null, e.message ?: e::class.simpleName)
      }
    if (session !== open) return
    session = null
    val took = ShellBlocks.duration(SystemClock.elapsedRealtime() - started)
    separate(if (end.exit != null) app.getString(R.string.shell_term_exit, end.exit, took) else app.getString(R.string.shell_term_dropped, end.problem.orEmpty(), took))
    // A debug container next to it is an answer for a pod only.
    _state.update { it.copy(live = false, noShell = key.talos == null && NoShell.terminal(end.exit, end.problem, typed)) }
  }

  /** What a key of the keys row stands for, sent as if typed. */
  fun send(bytes: ByteArray) {
    val open = session ?: return
    try {
      if (open.write(bytes)) {
        typed = true
        app.shell.active()
      }
    } catch (e: ReadOnlyException) {
      stop(e.message)
    } catch (_: NotUnlockedException) {
      // The window ends between two looks at it: this key is the first to ask.
      stop(app.getString(R.string.shell_term_locked))
    }
  }

  /**
   * Ends the open session, if any: the scrollback gets [line] as its last line, and its shell
   * is hung up before the connection closes. A session that ended by itself has written its
   * own last line already.
   */
  private fun stop(line: String?) {
    val open = session
    val job = running
    session = null
    running = null
    _state.update { it.copy(live = false) }
    if (open == null) {
      job?.cancel()
      return
    }
    line?.let(::separate)
    // On the app's scope: the shell is hung up even though this screen may be going away.
    app.appScope.launch {
      open.close()
      job?.cancel()
    }
  }

  /**
   * Ends what the last session left on the terminal (the alternate screen of an editor, a
   * hidden cursor, colors) and writes [text] as a dim line of its own under the scrollback.
   */
  private fun separate(text: String) {
    val leave = if (altScreen.active) LEAVE_ALT_SCREEN else ""
    altScreen.reset()
    terminal.feed("$leave$RESET\r\n\u001b[2m── $text ──\u001b[0m\r\n".toByteArray())
  }

  override fun onCleared() {
    stop(null)
    terminal.close()
  }

  private companion object {
    const val TICK_MS = 5_000L
    const val RESIZE_SETTLE_MS = 150L

    /** What runs in a debug container, as its image is one Lookout chose for its shell, and where the shell asked for is missing. */
    val PLAIN_SHELL = ShellChoice.command(ShellChoice.PLAIN, terminal = true)

    /** Back to the main screen, with the cursor where it was when the program left it. */
    const val LEAVE_ALT_SCREEN = "\u001b[?1049l"

    /** Leaves application cursor and keypad modes and bracketed paste, shows the cursor, resets colors. */
    const val RESET = "\u001b[?1l\u001b>\u001b[?2004l\u001b[?25h\u001b[0m"
  }
}
