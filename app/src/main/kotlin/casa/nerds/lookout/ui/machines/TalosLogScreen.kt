package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.refuse
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.batched
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.logs.LogLine
import casa.nerds.lookout.ui.logs.DockTitle
import casa.nerds.lookout.ui.logs.LogPane
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TalosLogState(val lines: List<LogLine> = emptyList(), val loading: Boolean = true, val error: ReadFailure? = null, val follow: Boolean = false, val filter: String = "")

/**
 * A Talos service's log, or the kernel's, read through the Talos API as one followed stream: it
 * starts with the recent lines (the whole kernel buffer, the service's last [TAIL]) and goes on
 * with new ones, so lines arrive once and in order. Paused, it resumes with new lines only.
 */
class TalosLogViewModel(private val app: LookoutApplication, private val key: TalosLogKey) : ViewModel() {
  private val _state = MutableStateFlow(TalosLogState(follow = true))
  val state: StateFlow<TalosLogState> = _state.asStateFlow()
  private var followJob: Job? = null
  private val parse: (String) -> LogLine = if (key.service == null) { line -> LogLine.parseDmesg(line) } else LogLine::parseService

  init {
    stream(replay = true)
  }

  fun setFilter(text: String) = _state.update { it.copy(filter = text) }

  fun toggleFollow() {
    if (_state.value.follow) {
      followJob?.cancel()
      _state.update { it.copy(follow = false, loading = false) }
    } else {
      stream(replay = false)
    }
  }

  private fun stream(replay: Boolean) {
    _state.update { it.copy(follow = true, error = null) }
    followJob =
      viewModelScope.launch {
        try {
          val c = (app.currentData() ?: refuse(txt(R.string.error_no_cluster))).talos()
          val lines =
            if (key.service == null) c.followDmesg(key.node, replay = replay)
            else c.followServiceLogs(key.node, key.service, tail = if (replay) TAIL else 0)
          // Lines come in bursts (the replay first); they are shown a batch at a time.
          lines.map(parse).flowOn(Dispatchers.Default).batched(BATCH_MS).collect { batch ->
            _state.update { it.copy(lines = (it.lines + batch).takeLast(MAX_LINES), loading = false) }
          }
          _state.update { it.copy(follow = false, loading = false) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { it.copy(follow = false, loading = false, error = app.failure(e)) }
        }
      }
  }

  private companion object {
    const val TAIL = 500
    const val MAX_LINES = 2_000
    const val BATCH_MS = 150L
  }
}

@Composable
fun TalosLogScreen(key: TalosLogKey, onBack: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm: TalosLogViewModel = viewModel(key = key.toString()) { TalosLogViewModel(app, key) }
  val state by vm.state.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val title = key.service ?: stringResource(R.string.machine_dmesg_title)
    // In the dock the title shares the row of the dock's controls.
    val docked = LocalDock.current?.expanded == false
    if (!docked) ScreenHeader(title, key.machine, onBack)
    LogPane(
      lines = state.lines,
      filter = state.filter,
      onFilter = vm::setFilter,
      loading = state.loading,
      error = state.error,
      follow = state.follow,
      onFollow = vm::toggleFollow,
      modifier = Modifier.weight(1f),
      // Kernel messages have no service: the file says what they are, as talosctl names them.
      exportName = listOf(key.machine, key.service ?: "dmesg"),
      head = if (docked) { { DockTitle(title, key.machine) } } else null,
    )
  }
}
