package casa.nerds.lookout.ui.components

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import androidx.compose.ui.res.pluralStringResource
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Kept
import casa.nerds.lookout.navigation.OnShortcut
import casa.nerds.lookout.navigation.Shortcut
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

/** [rememberRead] with a poll taken as of each use ([casa.nerds.lookout.data.ClusterData.read]). */
@Composable
fun <T> rememberRead(key: String, poll: () -> Long, fetch: suspend Clients.() -> T): Resource<T>? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  return remember(cluster.key, key) { app.data(cluster).read(key, poll, fetch) }
}

/** A refresh of [resource] that a person asked for, ahead of background reads; its page shows it ([LoadLine]). */
@Composable
fun rememberPull(resource: Resource<*>?): () -> Unit = remember<() -> Unit>(resource) { { resource?.refresh(Priority.USER) } }

/** What a pull of the page does, for a Retry on it: [onRefresh], then every read the page shows ([PageReads.pulled]). */
@Composable
fun rememberPagePull(onRefresh: () -> Unit): () -> Unit {
  val page = LocalPageReads.current
  val asked by rememberUpdatedState(onRefresh)
  return remember(page) {
    {
      asked()
      page?.pulled() ?: Unit
    }
  }
}

/**
 * Pull to refresh over [content]: the pull calls [onRefresh], for what the page reads by itself,
 * then reads again every read the page shows ([PageReads.pulled]). It lets go at once, the line
 * of the page ([LoadLine]) saying the rest. Without [wholePage], [onRefresh] alone says what is
 * read: Now leaves out what asks every machine of the cluster. [refreshing] keeps its spinner for
 * what is not a read of the page (a reveal waiting for the unlock).
 *
 * A keyboard asks for the same ([Shortcut.REFRESH]), as a mouse has nothing to pull with.
 *
 * Only a finger pulls. A scroll the system asks for (a scrolling screenshot, a screen reader)
 * comes to a page as a drag does: at the top of the page the pull would take it and answer that
 * the page moved, and the screenshot would hold the same strip again and again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRead(onRefresh: () -> Unit, modifier: Modifier = Modifier, refreshing: Boolean = false, wholePage: Boolean = true, content: @Composable BoxScope.() -> Unit) {
  val state = rememberPullToRefreshState()
  val whole = rememberPagePull(onRefresh)
  var touched by remember { mutableStateOf(false) }
  // A pull under way ends as it would, once the finger is up.
  val pulled by remember(state) { derivedStateOf { state.distanceFraction > 0f } }
  val read = if (wholePage) whole else onRefresh
  OnShortcut(Shortcut.REFRESH, read)
  PullToRefreshBox(isRefreshing = refreshing, onRefresh = read, modifier = modifier.touched { touched = it }, state = state, enabled = touched || pulled || refreshing, content = content)
}

/** Tells [onTouch] while a finger is on it, without taking anything from what is under it. */
private fun Modifier.touched(onTouch: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
  awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    onTouch(true)
    try {
      do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed })
    } finally {
      onTouch(false)
    }
  }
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
 * content and puts a compact notice above it, with the time it was read. Items of a list that
 * could not be read ([UnreadLine]) are counted in a line above the others. [navigate] opens the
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
          StaleStrip(s.problem, fixes)
          UnreadLine(s.value)
          Box(Modifier.weight(1f)) { content(s.value) }
        }
    }
  }
}

/** How many entries of [read] could not be read ([Kept.unread]), above those that were; nothing when all of them were. */
@Composable
fun UnreadLine(read: Any?) {
  val unread = Kept.unread(read)
  if (unread == 0) return
  Text(
    pluralStringResource(R.plurals.load_unread, unread, unread),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
  )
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
