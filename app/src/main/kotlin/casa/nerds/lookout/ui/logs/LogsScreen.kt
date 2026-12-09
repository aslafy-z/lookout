package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import kotlinx.coroutines.delay
import java.time.Instant
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.DockActions
import casa.nerds.lookout.ui.components.PageBack
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.kube.ContainerRole
import casa.nerds.lookout.kube.LogContainer
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.navigation.OwnerLink
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** The last part of a pod name (`jclkh`, or the ordinal of a StatefulSet pod), which tells replicas apart. */
private fun shortPod(pod: String) = pod.substringAfterLast('-')

/** The word a container chip carries after its name when it is not a regular container. */
private fun roleLabel(role: ContainerRole): Int? =
  when (role) {
    ContainerRole.REGULAR -> null
    ContainerRole.SIDECAR -> R.string.container_sidecar
    ContainerRole.INIT -> R.string.container_init
    ContainerRole.DEBUG -> R.string.container_debug
  }

@Composable
private fun podColor(i: Int): Color = LookoutTheme.colors.series.let { it[i.coerceAtLeast(0) % it.size] }

@Composable
fun LogsScreen(key: LogsKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val page = LocalPageReads.current
  val viewModel: LogsViewModel = viewModel(key = key.toString()) { LogsViewModel(app, key, page) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val tailStates by viewModel.tailStates.collectAsStateWithLifecycle()
  val reconnected by viewModel.reconnected.collectAsStateWithLifecycle()
  val lastLineAt by viewModel.lastLineAt.collectAsStateWithLifecycle()
  // Streams close while the screen is away and open again from their last line when it is back.
  LifecycleStartEffect(viewModel) {
    viewModel.foreground()
    onStopOrDispose { viewModel.background() }
  }
  // "Reconnected" says so a moment, then the row says "Live" again.
  val now by produceState(Instant.now(), reconnected) {
    value = Instant.now()
    if (reconnected != null) {
      delay(RECONNECTED_MS)
      value = Instant.now()
    }
  }
  val tailStatus = tailStatus(tailStates, paused = !state.follow, held = state.held.size, lastLineAt = lastLineAt, reconnected = reconnected, now = now)

  val docked = LocalDock.current?.expanded == false
  val pods = if (state.history) state.shownPods else state.allPods
  val what = if (pods.size > 1) pluralStringResource(R.plurals.logs_pods, pods.size, key.kind, pods.size) else null
  val from = if (state.history) state.store?.let { stringResource(R.string.logs_history_from, it) } else null
  val about = listOfNotNull(what, key.namespace, state.container, from).joinToString(" · ")
  // More pods than are followed: which ones are, and how to read another.
  val some = if (!state.history && state.allPods.size > state.pods.size) stringResource(R.string.logs_following_some, state.pods.size, state.allPods.size) else null
  // Why there is no live log to go back to.
  val gone = if (state.gone) stringResource(if (key.kind == "Pod") R.string.logs_gone_pod else R.string.logs_gone_workload, state.store.orEmpty()) else null
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    // In the dock the name, the controls and the filter share one header row, which the dock is dragged by.
    if (!docked) {
      Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        PageBack(onBack)
        Column(Modifier.weight(1f)) {
          Selectable { Text(key.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
          Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          some?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          OwnerLinks(state.belongs, navigate)
          gone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.healthWarn) }
        }
        DockActions()
      }
    }
    val shownPods = state.shownPods
    val window = state.window.label
    val containerChip: @Composable (LogContainer) -> Unit = { c ->
      FilterChip(
        selected = c.name == state.container,
        onClick = { viewModel.pickContainer(c.name) },
        label = {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(c.name, fontFamily = Mono)
            roleLabel(c.role)?.let { Text(stringResource(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        },
      )
    }
    // Containers get their own line: which one is read matters more than the other filters. In the dock they lead the chips.
    if (state.containers.size > 1 && !docked) {
      LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        items(state.containers, key = { "c-${it.name}" }) { containerChip(it) }
      }
    }
    LogPane(
      lines = state.fromPod,
      filter = state.filter,
      onFilter = viewModel::setFilter,
      loading = state.loading,
      error = state.error,
      follow = state.follow,
      // A history is read back, never followed.
      onFollow = if (state.history) null else viewModel::toggleFollow,
      followEnabled = !state.previous,
      // The same while the pods are: a line's row then recomposes only when its line changes.
      sources = remember(shownPods, state.onlyPod) { if (shownPods.size > 1 && state.onlyPod == null) LogSources(::shortPod) { podColor(shownPods.indexOf(it)) } else null },
      modifier = Modifier.weight(1f).padding(top = if (docked) 0.dp else 8.dp),
      exportName = listOf(state.onlyPod ?: key.name, state.container),
      empty = if (state.history) stringResource(R.string.logs_history_empty, state.store.orEmpty(), window) else null,
      onRetry = viewModel::retry,
      onPause = viewModel::toggleFollow,
      arrival = viewModel.arrival,
      tail = tailStatus?.let { status -> { TailRow(status, onResume = viewModel::toggleFollow, onRetry = viewModel::reconnect, podName = ::shortPod) } },
      reading =
        when {
          state.history -> stringResource(R.string.logs_history_reading, state.store.orEmpty(), window)
          state.previous -> stringResource(R.string.logs_previous_reading, state.container ?: key.name)
          // The step the log is at: the pods it connects to, one by name.
          state.pods.size > 1 -> pluralStringResource(R.plurals.logs_connecting_pods, state.pods.size, state.pods.size)
          else -> stringResource(R.string.logs_connecting, state.pods.singleOrNull() ?: key.name)
        },
      older =
        if (!state.history) null
        else
          LogOlder(
            loading = state.older == Older.LOADING,
            note =
              when (state.older) {
                Older.START -> stringResource(R.string.logs_history_start, window)
                Older.CAP -> pluralStringResource(R.plurals.logs_history_cap, state.lines.size, state.lines.size)
                else -> null
              },
            more = if (state.older == Older.MORE || state.older == Older.LOADING) viewModel::loadOlder else null,
          ),
      head =
        if (!docked) null
        else {
          { DockTitle(key.name, listOfNotNull(gone ?: about, some).joinToString(" · "), links = state.belongs, navigate = navigate, subtitleColor = if (gone != null) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant) }
        },
      chips = {
        if (docked && state.containers.size > 1) items(state.containers, key = { "c-${it.name}" }) { containerChip(it) }
        // What is gone has no live log to go back to: its history is the screen, not a choice.
        if (state.store != null && !state.gone) {
          item(key = "history") { FilterChip(selected = state.history, onClick = { viewModel.setHistory(!state.history) }, label = { Text(stringResource(R.string.logs_history)) }) }
        }
        if (state.history) {
          items(MetricWindow.entries, key = { "window-$it" }) { w -> FilterChip(selected = w == state.window, onClick = { viewModel.setWindow(w) }, label = { Text(w.label) }) }
        } else {
          // Only a container that restarted has a previous run to read.
          val hasPrevious = state.container in state.restarted
          item(key = "previous") {
            FilterChip(selected = state.previous, onClick = { viewModel.setPrevious(!state.previous) }, enabled = hasPrevious || state.previous, label = { Text(stringResource(R.string.logs_previous)) })
          }
        }
        if (shownPods.size > 1) {
          items(shownPods, key = { "pod-$it" }) { pod ->
            FilterChip(
              selected = state.onlyPod == pod,
              onClick = { viewModel.onlyPod(if (state.onlyPod == pod) null else pod) },
              leadingIcon = {
                // A pod whose stream is down says so on its chip, not over the lines of the others.
                when (tailStates[pod]) {
                  is TailState.Failed -> HealthGlyph(Health.WARN)
                  is TailState.Ended -> HealthGlyph(Health.FAIL)
                  else -> Box(Modifier.size(8.dp).background(podColor(shownPods.indexOf(pod)), CircleShape))
                }
              },
              label = { Text(shortPod(pod), fontFamily = Mono) },
            )
          }
        }
        // The pods not followed, after those that are, without a color: a tap follows one.
        if (!state.history) {
          items(state.allPods.filter { it !in state.pods }, key = { "other-$it" }) { pod ->
            FilterChip(selected = false, onClick = { viewModel.readPod(pod) }, label = { Text(shortPod(pod), fontFamily = Mono) })
          }
        }
      },
    )
  }
}

/**
 * What a log belongs to, as links on one line of its header, under the subtitle ("Deployment
 * web · Argo CD app shop"), each opening that page: the way forward from a log, Back keeping
 * the way back. Links in a sentence, blue, in the subtitle's type and spacing. Each is a
 * clickable of its own, so it takes taps over the 48 dp of a minimum touch target without
 * taking that room; between two links, the nearer one takes the tap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OwnerLinks(links: List<OwnerLink>, navigate: (NavKey) -> Unit) {
  if (links.isEmpty()) return
  val style = MaterialTheme.typography.bodySmall
  FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
    links.forEachIndexed { i, link ->
      if (i > 0) Text(" · ", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(link.label.text(), style = style, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { navigate(link.target) })
    }
  }
}
