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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Clients
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import kotlinx.coroutines.launch

sealed interface Load<out T> {
  data object Loading : Load<Nothing>

  data class Failed(val message: String) : Load<Nothing>

  /** [problem] is why the last refresh failed while [value] stays on screen. */
  data class Ready<T>(val value: T, val problem: String? = null) : Load<T>
}

/**
 * The read kept under [key] for the selected cluster (see [casa.nerds.lookout.data.ClusterData.read]),
 * or null when no cluster is selected.
 */
@Composable
fun <T> rememberRead(key: String, poll: Long = Resource.POLL, fetch: suspend Clients.() -> T): Resource<T>? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  return remember(cluster.key, key) { app.data(cluster).read(key, poll, fetch) }
}

/** A refresh of [resource] that a person asked for, ahead of background reads. */
@Composable
fun rememberPull(resource: Resource<*>?): Pair<Boolean, () -> Unit> {
  var pulling by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  return pulling to {
    if (resource != null) {
      pulling = true
      scope.launch {
        try {
          resource.refresh(Priority.USER).await()
        } finally {
          pulling = false
        }
      }
    }
  }
}

@Composable
private fun <T> loadOf(resource: Resource<T>?): Load<T> {
  if (resource == null) return Load.Failed(stringResource(R.string.load_no_cluster))
  val loaded by resource.state.collectAsStateWithLifecycle()
  val value = loaded.value
  val error = loaded.error
  return when {
    value != null -> Load.Ready(value, error)
    error != null -> Load.Failed(error)
    else -> Load.Loading
  }
}

/**
 * Shows a spinner, the error, or [content] for a read, under pull to refresh, which reads it
 * again ahead of background reads. Collecting it keeps it polled. A failed refresh leaves the
 * value on screen with a note at the bottom. It fills the screen: inside a scrolling list, use
 * [LoadInline].
 */
@Composable
fun <T> LoadContent(resource: Resource<T>?, content: @Composable (T) -> Unit) {
  val (pulling, pull) = rememberPull(resource)
  LoadBody(loadOf(resource), pulling, pull, content)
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
fun <T> LoadInline(resource: Resource<T>?, content: @Composable (T) -> Unit) {
  when (val s = loadOf(resource)) {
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
