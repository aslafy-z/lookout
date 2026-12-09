package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Clients
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.ui.theme.LookoutTheme
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.onTalos
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.text.txt
import java.time.Instant
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect

sealed interface Load<out T> {
  data object Loading : Load<Nothing>

  /** Nothing to show: [notice] says why, in the room of the content. */
  data class Failed(val notice: Notice) : Load<Nothing>

  /** [problem] is why the last refresh failed while [value], read earlier, stays on screen. */
  data class Ready<T>(val value: T, val problem: Notice? = null) : Load<T>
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
private fun <T> loadOf(resource: Resource<T>?, talos: Boolean): Load<T> {
  if (resource == null) return Load.Failed(Notice(Cause.INFO, txt(R.string.load_no_cluster), freshness = Freshness.Missing))
  val loaded by resource.collectOnPage()
  return loaded.toLoad(talos)
}

/**
 * What a page shows of [this]: its value with, when the last refresh failed, a stale notice dated
 * when the value was last read; the failure alone when nothing was read; else the spinner. A
 * value a stream keeps current is not stale, whatever a read beside it said. [talos] is a page
 * that reads the Talos API ([onTalos]).
 */
internal fun <T> Loaded<T>.toLoad(talos: Boolean = false): Load<T> {
  val failure = if (talos) error?.onTalos()?.toNotice()?.onTalos() else error?.toNotice()
  return when {
    value != null -> Load.Ready(value, failure?.takeIf { !live }?.stale(Instant.ofEpochMilli(fetchedAt)))
    failure != null -> Load.Failed(failure)
    else -> Load.Loading
  }
}

/**
 * Shows a spinner, a notice, or [content] for a read, under pull to refresh, which reads it
 * again ahead of background reads. Collecting it keeps it polled. A read that fails with nothing
 * to show is an expanded notice in the room of the content; a refresh that fails keeps the
 * content and puts a compact notice above it, with the time it was read. [navigate] opens the
 * page where a person mends the failure (the cluster's, or the Talos page on a [talos] page).
 */
@Composable
fun <T> LoadContent(resource: Resource<T>?, navigate: ((NavKey) -> Unit)?, talos: Boolean = false, content: @Composable (T) -> Unit) {
  val pull = rememberPull(resource)
  LoadBody(loadOf(resource, talos), pull, clusterFixes(navigate, pull), content)
}

@Composable
private fun <T> LoadBody(state: Load<T>, onRefresh: () -> Unit, fixes: Map<Fix, () -> Unit>, content: @Composable (T) -> Unit) {
  PullToRead(onRefresh, Modifier.fillMaxSize()) {
    when (val s = state) {
      Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      // Scrollable so the pull gesture can retry.
      is Load.Failed -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { NoticeView(s.notice, fixes = fixes) }
      is Load.Ready ->
        Column(Modifier.fillMaxSize()) {
          // The strip comes and goes as the reads fail and pass: it slides, so the rows under it do not jump.
          // While it leaves, it shows what it said last.
          var last by remember { mutableStateOf<Notice?>(null) }
          LaunchedEffect(s.problem) { s.problem?.let { last = it } }
          AnimatedVisibility(s.problem != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            (s.problem ?: last)?.let { NoticeView(it, fixes = fixes, now = rememberNow()) }
          }
          Box(Modifier.weight(1f)) { content(s.value) }
        }
    }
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
