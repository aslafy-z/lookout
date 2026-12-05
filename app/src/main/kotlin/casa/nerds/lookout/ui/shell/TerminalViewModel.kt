package casa.nerds.lookout.ui.shell

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.data.ReadOnlyException
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.data.ShellWindow
import casa.nerds.lookout.data.TerminalEvent
import casa.nerds.lookout.data.TerminalSession
import casa.nerds.lookout.navigation.ShellKey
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
  /** Whether a session is open: typing reaches the container. */
  val live: Boolean = false,
)

/**
 * A terminal in one container of the cluster selected when the screen opened. The emulator and
 * its scrollback live here, in memory, until the screen closes; sessions come and go under it,
 * each ending with a line in the scrollback that says how.
 */
class TerminalViewModel(private val app: LookoutApplication, private val key: ShellKey) : ViewModel() {
  private val cluster = app.clusters.selected.value
  private val place = cluster?.let { ShellPlace(it.key, ExecTarget(key.namespace, key.pod, key.container)) }

  val terminal: Terminal = Terminals.create()

  private val _state = MutableStateFlow(TerminalUiState(cluster?.context.orEmpty(), unlocked = place != null && app.shell.covers(place)))
  val state: StateFlow<TerminalUiState> = _state.asStateFlow()

  private var session: TerminalSession? = null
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
        if (!unlocked) stop(ShellWindow.ENDED, app.getString(R.string.shell_term_locked))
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

  /** The owner confirmed again on this screen. */
  fun unlock() {
    place?.let(app.shell::unlock)
  }

  /** Opens a new shell under the scrollback, unless one is open or the window is closed. */
  fun connect() {
    if (cluster == null || place == null || running?.isActive == true || !app.shell.covers(place)) return
    app.shell.active()
    _state.update { it.copy(live = true) }
    running =
      sessions.launch {
        val started = SystemClock.elapsedRealtime()
        var open: TerminalSession? = null
        val end =
          try {
            val opened = app.data(cluster).terminal(place.target, key.shell)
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
        if (session !== open) return@launch
        session = null
        val took = ShellBlocks.duration(SystemClock.elapsedRealtime() - started)
        separate(if (end.exit != null) app.getString(R.string.shell_term_exit, end.exit, took) else app.getString(R.string.shell_term_dropped, end.problem.orEmpty(), took))
        _state.update { it.copy(live = false) }
      }
  }

  /** What a key of the keys row stands for, sent as if typed. */
  fun send(bytes: ByteArray) {
    val open = session ?: return
    try {
      if (open.write(bytes)) app.shell.active()
    } catch (e: ReadOnlyException) {
      stop(e.message, e.message)
    }
  }

  /**
   * Ends the open session, if any: its record gets [drop] as the reason, the scrollback [line]
   * as its last line, and its shell is hung up before the connection closes. A session that
   * ended by itself has written both already.
   */
  private fun stop(drop: String?, line: String?) {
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
    // On the app's scope: the record is completed and the shell hung up even though this screen may be going away.
    app.appScope.launch {
      open.close(drop)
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
    stop(null, null)
    terminal.close()
  }

  private companion object {
    const val TICK_MS = 5_000L
    const val RESIZE_SETTLE_MS = 150L

    /** Back to the main screen, with the cursor where it was when the program left it. */
    const val LEAVE_ALT_SCREEN = "\u001b[?1049l"

    /** Leaves application cursor and keypad modes and bracketed paste, shows the cursor, resets colors. */
    const val RESET = "\u001b[?1l\u001b>\u001b[?2004l\u001b[?25h\u001b[0m"
  }
}
