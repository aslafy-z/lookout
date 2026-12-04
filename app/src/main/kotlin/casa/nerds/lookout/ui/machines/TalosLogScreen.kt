package casa.nerds.lookout.ui.machines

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
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.logs.LogLine
import casa.nerds.lookout.ui.logs.LogPane
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TalosLogState(val lines: List<LogLine> = emptyList(), val loading: Boolean = true, val error: String? = null, val follow: Boolean = false, val filter: String = "")

/** A Talos service's log, or the kernel's, read through the Talos API: the tail, then follow. */
class TalosLogViewModel(private val app: LookoutApplication, private val key: TalosLogKey) : ViewModel() {
  private val _state = MutableStateFlow(TalosLogState())
  val state: StateFlow<TalosLogState> = _state.asStateFlow()
  private var client: TalosClient? = null
  private var followJob: Job? = null
  private val parse: (String) -> LogLine = if (key.service == null) LogLine::parseDmesg else LogLine::parseService

  init {
    viewModelScope.launch {
      try {
        val c = app.currentTalos().also { client = it }
        val raw = if (key.service == null) c.dmesg(key.node, tail = MAX_LINES) else c.serviceLogs(key.node, key.service, tail = TAIL)
        _state.update { it.copy(lines = raw.map(parse), loading = false) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(loading = false, error = e.message ?: e::class.simpleName) }
      }
    }
  }

  fun setFilter(text: String) = _state.update { it.copy(filter = text) }

  fun toggleFollow() {
    if (_state.value.follow) {
      followJob?.cancel()
      _state.update { it.copy(follow = false) }
      return
    }
    val c = client ?: return
    _state.update { it.copy(follow = true, error = null) }
    // The stream replays lines already shown (Talos has no "since"); those are dropped.
    val seen = _state.value.lines.takeLast(MAX_LINES).toHashSet()
    val stream = if (key.service == null) c.followDmesg(key.node) else c.followServiceLogs(key.node, key.service)
    followJob =
      viewModelScope.launch {
        try {
          stream.collect { raw ->
            val line = parse(raw)
            if (seen.remove(line)) return@collect
            _state.update { it.copy(lines = (it.lines + line).takeLast(MAX_LINES)) }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { it.copy(follow = false, error = e.message ?: e::class.simpleName) }
        }
      }
  }

  private companion object {
    const val TAIL = 500
    const val MAX_LINES = 2_000
  }
}

@Composable
fun TalosLogScreen(key: TalosLogKey, onBack: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm: TalosLogViewModel = viewModel(key = key.toString()) { TalosLogViewModel(app, key) }
  val state by vm.state.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(key.service ?: stringResource(R.string.machine_dmesg_title), key.machine, onBack)
    LogPane(
      lines = state.lines,
      filter = state.filter,
      onFilter = vm::setFilter,
      loading = state.loading,
      error = state.error,
      follow = state.follow,
      onFollow = vm::toggleFollow,
      modifier = Modifier.weight(1f),
    )
  }
}
