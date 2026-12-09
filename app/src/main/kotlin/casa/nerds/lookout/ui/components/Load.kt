package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Clients
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme

sealed interface Load<out T> {
  data object Loading : Load<Nothing>

  /** [failure] is the failed read, null when there is nothing to read ([message] says why). */
  data class Failed(val message: String, val failure: ReadFailure? = null) : Load<Nothing>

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

/** A refresh of [resource] that a person asked for, ahead of background reads; its page shows it ([LoadLine]). */
@Composable
fun rememberPull(resource: Resource<*>?): () -> Unit = remember<() -> Unit>(resource) { { resource?.refresh(Priority.USER) } }

/**
 * Pull to refresh over [content]: the pull calls [onRefresh] and lets go at once, the line of
 * the page ([LoadLine]) saying the rest. [refreshing] keeps its spinner for what is not a read
 * of the page (a reveal waiting for the unlock).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRead(onRefresh: () -> Unit, modifier: Modifier = Modifier, refreshing: Boolean = false, content: @Composable BoxScope.() -> Unit) {
  PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier, content = content)
}

@Composable
private fun <T> loadOf(resource: Resource<T>?): Load<T> {
  if (resource == null) return Load.Failed(stringResource(R.string.load_no_cluster))
  val loaded by resource.collectOnPage()
  val value = loaded.value
  val failure = loaded.error
  val error = failure?.line()
  return when {
    value != null -> Load.Ready(value, error)
    error != null -> Load.Failed(error, failure)
    else -> Load.Loading
  }
}

/**
 * Shows a spinner, the error, or [content] for a read, under pull to refresh, which reads it
 * again ahead of background reads. Collecting it keeps it polled. A failed refresh leaves the
 * value on screen with a note at the bottom. It fills the screen.
 */
@Composable
fun <T> LoadContent(resource: Resource<T>?, content: @Composable (T) -> Unit) {
  LoadBody(loadOf(resource), rememberPull(resource), content)
}

@Composable
private fun <T> LoadBody(state: Load<T>, onRefresh: () -> Unit, content: @Composable (T) -> Unit) {
  PullToRead(onRefresh, Modifier.fillMaxSize()) {
    when (val s = state) {
      Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      // Scrollable so the pull gesture can retry.
      is Load.Failed ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
          val failure = s.failure
          if (failure != null) ReadFailed(failure, Modifier.padding(16.dp), onRetry = onRefresh)
          else ReadFailed(s.message, Modifier.padding(16.dp), FailureTone.FAILING)
        }
      is Load.Ready ->
        Box(Modifier.fillMaxSize()) {
          content(s.value)
          s.problem?.let { RefreshProblem(it, Modifier.align(Alignment.BottomCenter)) }
        }
    }
  }
}

/** A note that the data on screen is older because the last refresh failed. */
@Composable
fun RefreshProblem(message: String, modifier: Modifier = Modifier) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.errorContainer, modifier = modifier.fillMaxWidth().padding(12.dp)) {
    Text(stringResource(R.string.load_stale, message), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(12.dp))
  }
}

/**
 * A part of a page on its first read: a small spinner where its content will come, then what
 * it reads ([text], with its source when it has one). The spinner is gray, as every progress.
 */
@Composable
fun Reading(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodySmall) {
  Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    CircularProgressIndicator(Modifier.size(16.dp), color = LookoutTheme.colors.usage, strokeWidth = 2.dp, trackColor = Color.Transparent)
    Text(text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
