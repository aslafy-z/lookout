package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface Load<out T> {
  data object Loading : Load<Nothing>

  data class Failed(val message: String) : Load<Nothing>

  /** [problem] is why the last refresh failed while [value] stays on screen. */
  data class Ready<T>(val value: T, val problem: String? = null) : Load<T>
}

/**
 * Runs one suspending read and keeps its result in [cache] under [cacheKey]: a screen opened
 * again shows the cached value at once and reads again behind it only when that value is stale.
 */
class LoadViewModel<T>(private val cache: ScreenCache, private val cacheKey: String, private val block: suspend () -> T) : ViewModel() {
  private val _state = MutableStateFlow<Load<T>>(Load.Loading)
  val state: StateFlow<Load<T>> = _state.asStateFlow()
  private val _pulling = MutableStateFlow(false)

  /** A refresh the user asked for (pull or button) is running. */
  val pulling: StateFlow<Boolean> = _pulling.asStateFlow()
  private var job: Job? = null

  init {
    val cached = cache.get<T>(cacheKey)
    if (cached != null) _state.value = Load.Ready(cached.first)
    if (cached == null || cached.second > ScreenCache.FRESH_MS) refresh(byUser = false)
  }

  /** Reads again; [byUser] shows the pull indicator until it answers. */
  fun refresh(byUser: Boolean = true) {
    if (job?.isActive == true) {
      if (byUser) _pulling.value = true
      return
    }
    if (byUser) _pulling.value = true
    job =
      viewModelScope.launch {
        try {
          val value = block()
          cache.put(cacheKey, value)
          _state.value = Load.Ready(value)
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          val message = e.message ?: e::class.simpleName.orEmpty()
          _state.value = (_state.value as? Load.Ready)?.copy(problem = message) ?: Load.Failed(message)
        } finally {
          _pulling.value = false
        }
      }
  }
}

/** A [LoadViewModel] whose cached value belongs to the selected cluster. */
@Composable
fun <T> rememberLoad(key: String, block: suspend () -> T): LoadViewModel<T> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cacheKey = "${app.clusters.selected.value?.key}|$key"
  return viewModel(key = cacheKey) { LoadViewModel(app.screens, cacheKey, block) }
}

/**
 * Shows a spinner, the error, or [content] for a loaded value, under pull to refresh. A failed
 * refresh leaves the value on screen with a note at the bottom. It fills the screen: inside a
 * scrolling list, use [LoadInline].
 */
@Composable
fun <T> LoadContent(vm: LoadViewModel<T>, content: @Composable (T) -> Unit) {
  val state by vm.state.collectAsStateWithLifecycle()
  val pulling by vm.pulling.collectAsStateWithLifecycle()
  LoadBody(state, pulling, { vm.refresh() }, content)
}

/**
 * [LoadContent] for a list shared between screens: collecting it keeps it polled, and a pull
 * reads it again ahead of background reads.
 */
@Composable
fun <T> LoadContent(resource: Resource<T>, content: @Composable (T) -> Unit) {
  val loaded by resource.state.collectAsStateWithLifecycle()
  var pulling by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val value = loaded.value
  val error = loaded.error
  val state = when {
    value != null -> Load.Ready(value, error)
    error != null -> Load.Failed(error)
    else -> Load.Loading
  }
  LoadBody(state, pulling, {
    pulling = true
    scope.launch {
      try {
        resource.refresh(Priority.USER).await()
      } finally {
        pulling = false
      }
    }
  }, content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> LoadBody(state: Load<T>, pulling: Boolean, onRefresh: () -> Unit, content: @Composable (T) -> Unit) {
  PullToRefreshBox(isRefreshing = pulling, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
    when (val s = state) {
      Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      // Scrollable so the pull gesture can retry.
      is Load.Failed ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
          Text(s.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
          Text(stringResource(R.string.load_pull_retry), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
        }
      is Load.Ready ->
        Box(Modifier.fillMaxSize()) {
          content(s.value)
          s.problem?.let { RefreshProblem(it, Modifier.align(Alignment.BottomCenter)) }
        }
    }
  }
}

/**
 * [LoadContent] for a part of a screen that sits inside a scrolling list (a metrics panel): no
 * pull to refresh and no full-height box, which a scrolling parent cannot measure.
 */
@Composable
fun <T> LoadInline(vm: LoadViewModel<T>, content: @Composable (T) -> Unit) {
  val state by vm.state.collectAsStateWithLifecycle()
  when (val s = state) {
    Load.Loading -> CircularProgressIndicator(Modifier.padding(16.dp))
    is Load.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
    is Load.Ready ->
      Column {
        content(s.value)
        s.problem?.let { RefreshProblem(it) }
      }
  }
}

/** A note that the data on screen is older because the last refresh failed. */
@Composable
fun RefreshProblem(message: String, modifier: Modifier = Modifier) {
  Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = modifier.fillMaxWidth().padding(12.dp)) {
    Text(stringResource(R.string.load_stale, message), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(12.dp))
  }
}
