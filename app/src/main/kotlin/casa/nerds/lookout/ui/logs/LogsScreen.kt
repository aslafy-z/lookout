package casa.nerds.lookout.ui.logs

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
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.kube.ContainerRole
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.navigation.OwnerLink
import androidx.navigation3.runtime.NavKey
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
  val viewModel: LogsViewModel = viewModel(key = key.toString()) { LogsViewModel(app, key) }
  val state by viewModel.state.collectAsStateWithLifecycle()

  val docked = LocalDock.current?.expanded == false
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      PageBack(onBack)
      Column(Modifier.weight(1f)) {
        Selectable { Text(key.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
        val pods = if (state.history) state.shownPods else state.allPods
        val what = if (pods.size > 1) pluralStringResource(R.plurals.logs_pods, pods.size, key.kind, pods.size) else null
        val from = if (state.history) state.store?.let { stringResource(R.string.logs_history_from, it) } else null
        Text(listOfNotNull(what, key.namespace, state.container, from).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Why there is no live log to go back to.
        // More pods than are followed: which ones are, and how to read another.
        if (!state.history && state.allPods.size > state.pods.size) {
          Text(stringResource(R.string.logs_following_some, state.pods.size, state.allPods.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.gone) Text(stringResource(if (key.kind == "Pod") R.string.logs_gone_pod else R.string.logs_gone_workload, state.store.orEmpty()), style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.healthWarn)
      }
      // In the dock the links share the title's line: the lines of the log get the height.
      if (docked) OwnerLinks(state.belongs, navigate, inline = true)
      DockActions()
    }
    if (!docked) OwnerLinks(state.belongs, navigate)
    val pods = state.shownPods
    val window = state.window.label
    // Containers get their own line: which one is read matters more than the other filters.
    if (state.containers.size > 1) {
      LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        items(state.containers, key = { "c-${it.name}" }) { c ->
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
      sources = if (pods.size > 1 && state.onlyPod == null) LogSources(::shortPod) { podColor(pods.indexOf(it)) } else null,
      modifier = Modifier.weight(1f).padding(top = 8.dp),
      exportName = listOf(state.onlyPod ?: key.name, state.container),
      empty = if (state.history) stringResource(R.string.logs_history_empty, state.store.orEmpty(), window) else null,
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
      chips = {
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
        if (pods.size > 1) {
          items(pods, key = { "pod-$it" }) { pod ->
            FilterChip(
              selected = state.onlyPod == pod,
              onClick = { viewModel.onlyPod(if (state.onlyPod == pod) null else pod) },
              leadingIcon = { Box(Modifier.size(8.dp).background(podColor(pods.indexOf(pod)), CircleShape)) },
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
 * What a log belongs to, as links on one line under its header ("Deployment web · Argo CD app
 * shop"), each opening that page: the way forward from a log, Back keeping the way back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OwnerLinks(links: List<OwnerLink>, navigate: (NavKey) -> Unit, inline: Boolean = false) {
  if (links.isEmpty()) return
  // The text of the first link lines up with the title, after Back; its button reaches 8 dp before it. On the title's own line ([inline]) it follows it.
  FlowRow(if (inline) Modifier.padding(end = 8.dp) else Modifier.padding(start = 44.dp, end = 16.dp), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
    links.forEachIndexed { i, link ->
      if (i > 0) Text("·", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      TextButton(onClick = { navigate(link.target) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(link.label.text(), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
      }
    }
  }
}
