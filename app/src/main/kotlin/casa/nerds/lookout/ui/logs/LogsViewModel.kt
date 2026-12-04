package casa.nerds.lookout.ui.logs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.navigation.LogsKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LogLine(val time: String?, val text: String) {
  val isError: Boolean
    get() = ERROR.containsMatchIn(text)

  companion object {
    private val ERROR = Regex("""\b(error|fatal|panic|exception|traceback)\b""", RegexOption.IGNORE_CASE)

    /** Splits the RFC 3339 timestamp the API adds with timestamps=true. */
    fun parse(raw: String): LogLine {
      val space = raw.indexOf(' ')
      val head = if (space > 0) raw.substring(0, space) else ""
      return if (head.length >= 20 && head[4] == '-' && head[10] == 'T') LogLine(head.substring(11, 19), raw.substring(space + 1)) else LogLine(null, raw)
    }
  }
}

data class LogsUiState(
  val containers: List<String> = emptyList(),
  val container: String? = null,
  val previous: Boolean = false,
  val follow: Boolean = false,
  val filter: String = "",
  val lines: List<LogLine> = emptyList(),
  val loading: Boolean = true,
  val error: String? = null,
) {
  val shown: List<LogLine>
    get() {
      if (filter.isBlank()) return lines
      val regex = runCatching { Regex(filter, RegexOption.IGNORE_CASE) }.getOrNull()
      return lines.filter { if (regex != null) regex.containsMatchIn(it.text) else it.text.contains(filter, ignoreCase = true) }
    }
}

/** Shows the last lines of one container, the current or the previous run, and can follow it. */
class LogsViewModel(private val app: LookoutApplication, private val key: LogsKey) : ViewModel() {

  private val _state = MutableStateFlow(LogsUiState(container = key.container, previous = key.previous))
  val state: StateFlow<LogsUiState> = _state.asStateFlow()
  private var followJob: Job? = null
  private var client: KubeClient? = null

  init {
    viewModelScope.launch {
      try {
        val (_, c) = app.currentKube() ?: throw IllegalStateException("No cluster selected")
        client = c
        val pod = c.getPod(key.namespace, key.pod)
        val names = pod.spec.containers.map { it.name }
        val pick = key.container ?: pod.status.containerStatuses.maxByOrNull { it.restartCount }?.name ?: names.firstOrNull()
        _state.update { it.copy(containers = names, container = pick) }
        reload()
      } catch (e: Exception) {
        _state.update { it.copy(loading = false, error = e.message) }
      }
    }
  }

  fun pickContainer(name: String) {
    _state.update { it.copy(container = name) }
    reload()
  }

  fun setPrevious(previous: Boolean) {
    _state.update { it.copy(previous = previous, follow = if (previous) false else it.follow) }
    reload()
  }

  fun setFilter(text: String) = _state.update { it.copy(filter = text) }

  fun toggleFollow() {
    val follow = !_state.value.follow
    _state.update { it.copy(follow = follow, previous = if (follow) false else it.previous) }
    if (follow) startFollow() else followJob?.cancel()
  }

  private fun reload() {
    followJob?.cancel()
    val c = client ?: return
    val s = _state.value
    _state.update { it.copy(loading = true, error = null) }
    viewModelScope.launch {
      try {
        val text = c.logs(key.namespace, key.pod, s.container, s.previous, TAIL)
        if (text.startsWith("unable to retrieve container logs")) throw IllegalStateException(UNAVAILABLE)
        _state.update { it.copy(lines = text.lineSequence().filter { l -> l.isNotEmpty() }.map(LogLine::parse).toList(), loading = false) }
        if (_state.value.follow) startFollow()
      } catch (e: Exception) {
        _state.update { it.copy(lines = emptyList(), loading = false, error = e.message) }
      }
    }
  }

  private fun startFollow() {
    followJob?.cancel()
    val c = client ?: return
    val s = _state.value
    followJob =
      viewModelScope.launch {
        try {
          c.followLogs(key.namespace, key.pod, s.container, tailLines = 0).collect { raw ->
            _state.update { it.copy(lines = (it.lines + LogLine.parse(raw)).takeLast(MAX_LINES)) }
          }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { it.copy(follow = false, error = e.message) }
        }
      }
  }

  private companion object {
    const val TAIL = 500
    const val MAX_LINES = 2_000
    const val UNAVAILABLE = "This run's log is no longer kept by the kubelet."
  }
}
