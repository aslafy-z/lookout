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

/**
 * A Talos service's log, or the kernel's, read through the Talos API as one followed stream: it
 * starts with the recent lines (the whole kernel buffer, the service's last [TAIL]) and goes on
 * with new ones, so lines arrive once and in order. Paused, it resumes with new lines only.
 */
class TalosLogViewModel(private val app: LookoutApplication, private val key: TalosLogKey) : ViewModel() {
  private val _state = MutableStateFlow(TalosLogState(follow = true))
  val state: StateFlow<TalosLogState> = _state.asStateFlow()
  private var followJob: Job? = null
  private val parse: (String) -> LogLine = if (key.service == null) LogLine::parseDmesg else LogLine::parseService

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
          val c = app.currentTalos()
          val lines =
            if (key.service == null) c.followDmesg(key.node, replay = replay)
            else c.followServiceLogs(key.node, key.service, tail = if (replay) TAIL else 0)
          // Lines come in bursts (the replay first); they are shown a batch at a time.
          lines.chunkedByTime(BATCH_MS).collect { batch ->
            _state.update { it.copy(lines = (it.lines + batch.map(parse)).takeLast(MAX_LINES), loading = false) }
          }
          _state.update { it.copy(follow = false, loading = false) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { it.copy(follow = false, loading = false, error = e.message ?: e::class.simpleName) }
        }
      }
  }

  private companion object {
    const val TAIL = 500
    const val MAX_LINES = 2_000
    const val BATCH_MS = 150L
  }
}

/** Items gathered for up to [ms] after the first of each batch, so a burst updates the screen once. */
private fun <T> kotlinx.coroutines.flow.Flow<T>.chunkedByTime(ms: Long) = kotlinx.coroutines.flow.channelFlow {
  val batch = mutableListOf<T>()
  var flushing: Job? = null
  collect { item ->
    synchronized(batch) { batch += item }
    if (flushing?.isActive != true) {
      flushing = launch {
        kotlinx.coroutines.delay(ms)
        val out = synchronized(batch) { batch.toList().also { batch.clear() } }
        send(out)
      }
    }
  }
  flushing?.join()
  val rest = synchronized(batch) { batch.toList() }
  if (rest.isNotEmpty()) send(rest)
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
