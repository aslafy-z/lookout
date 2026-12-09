package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import casa.nerds.lookout.store.LogSelector
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import kotlinx.coroutines.delay
import java.time.Instant
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.LifecycleStartEffect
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
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LogsKey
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

/** How the streams of [states] of one pod stand together, for its chip: failed when one failed, over when all are. */
private fun podState(states: Map<String, TailState>, pod: String): TailState? {
  val mine = states.filterKeys { LogStream.of(it).pod == pod }.values
  return mine.firstOrNull { it is TailState.Failed } ?: mine.firstOrNull()?.takeIf { mine.all { s -> s is TailState.Ended } }
}

/** The mark a chip leads with: a glyph for a source whose streams are down, else its color. */
@Composable
private fun SourceMark(state: TailState?, color: Color) {
  when (state) {
    is TailState.Failed -> HealthGlyph(Health.WARN)
    // A container that ended well (a Job's run) is no failure: it keeps its color.
    is TailState.Ended -> if (endedWell(state.end)) Box(Modifier.size(8.dp).background(color, CircleShape)) else HealthGlyph(Health.FAIL)
    else -> Box(Modifier.size(8.dp).background(color, CircleShape))
  }
}

@Composable
fun LogsScreen(key: LogsKey, onBack: () -> Unit) {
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
  val tailStatus = tailStatus(tailStates, paused = !state.follow, held = state.held.size, lastLineAt = lastLineAt, reconnected = reconnected, now = now, lines = state.lines.isNotEmpty())

  val docked = LocalDock.current?.expanded == false
  val pods = if (state.history) state.shownPods else state.allPods
  val what = if (pods.size > 1) pluralStringResource(R.plurals.logs_pods, pods.size, key.kind, pods.size) else null
  val from = if (state.history) state.store?.let { stringResource(R.string.logs_history_from, it) } else null
  val reading = if (state.all && state.allContainers.size > 1) stringResource(R.string.logs_about_all_containers) else state.container
  val about = listOfNotNull(what, key.namespace, reading, from).joinToString(" · ")
  // More pods than are followed: which ones are, why, and how to read another.
  val some =
    when {
      state.history || state.allPods.size <= state.pods.size -> null
      state.streamCapped -> stringResource(R.string.logs_following_streams, state.pods.size, state.allPods.size, PodLogs.MAX_STREAMS)
      else -> stringResource(R.string.logs_following_some, state.pods.size, state.allPods.size)
    }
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
          gone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.healthWarn) }
        }
        DockActions()
      }
    }
    val shownPods = state.shownPods
    val window = state.window.label
    val selector by app.logSelector.selector.collectAsStateWithLifecycle()
    val tabs = selector != LogSelector.CHIPS
    // Tabs read every container and filter on screen; the container the log opened on is the tab picked first.
    var tabPod by rememberSaveable(selector) { mutableStateOf<String?>(null) }
    var tabContainer by rememberSaveable(selector) { mutableStateOf<String?>(null) }
    LaunchedEffect(tabs, state.allContainers.size, state.all) {
      if (tabs && !state.all && state.allContainers.size > 1) {
        tabContainer = state.container
        viewModel.setAll(true)
      }
    }
    val allChip: @Composable () -> Unit = { FilterChip(selected = state.all, onClick = { viewModel.setAll(!state.all) }, label = { Text(stringResource(R.string.logs_all_containers)) }) }
    val containerChip: @Composable (LogContainer) -> Unit = { c ->
      val read = state.all && c.name in state.allContainers
      FilterChip(
        selected = if (state.all) c.name == state.onlyContainer else c.name == state.container,
        onClick = { viewModel.pickContainer(c.name) },
        // In a pod's log, read with the others: its color, or a glyph when its stream is down. A workload's log colors its pods, not its containers.
        leadingIcon =
          if (!read || tagged(key)) null
          else {
            { SourceMark(state.pods.singleOrNull()?.let { pod -> tailStates[LogStream(pod, c.name).key] }, podColor(state.containers.indexOf(c))) }
          },
        label = {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(c.name, fontFamily = Mono)
            roleLabel(c.role)?.let { Text(stringResource(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        },
      )
    }
    // Containers get their own line: which ones are read matters more than the other filters. In the dock they lead the chips.
    val severalContainers = state.allContainers.size > 1
    if (!tabs && state.containers.size > 1 && !docked) {
      LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        if (severalContainers) item(key = "c-all") { allChip() }
        items(state.containers, key = { "c-${it.name}" }) { containerChip(it) }
      }
    }
    val pane: @Composable (Modifier, String?, String?, Boolean) -> Unit = { modifier, podFilter, containerFilter, podChips ->
    // A pod's lines are told apart by container, a workload's by pod: the color follows what varies most.
    val byPod = shownPods.size > 1 && podFilter == null
    val byContainer = state.byContainer && containerFilter == null
    LogPane(
      lines = remember(state.lines, podFilter, containerFilter) { state.lines.filter { (podFilter == null || it.source == podFilter) && (containerFilter == null || it.container == containerFilter || it.marker != null && it.container == null) } },
      filter = state.filter,
      onFilter = viewModel::setFilter,
      loading = state.loading,
      error = state.error,
      follow = state.follow,
      // A history is read back, never followed.
      onFollow = if (state.history) null else viewModel::toggleFollow,
      followEnabled = !state.previous,
      // The same while the pods and containers are: a line's row then recomposes only when its line changes.
      sources =
        remember(shownPods, byPod, byContainer, state.containers) {
          if (!byPod && !byContainer) null
          else
            LogSources(
              label = { l -> listOfNotNull(l.source?.takeIf { byPod }?.let(::shortPod), l.container?.takeIf { byContainer }).joinToString("/").ifEmpty { null } },
              color = { l -> if (byPod) podColor(shownPods.indexOf(l.source)) else podColor(state.containers.indexOfFirst { it.name == l.container }) },
              pods = byPod,
              containers = byContainer,
            )
        },
      modifier = modifier,
      exportName = listOf(podFilter ?: key.name, containerFilter ?: state.container.takeIf { !state.all }),
      empty = if (state.history) stringResource(R.string.logs_history_empty, state.store.orEmpty(), window) else null,
      onRetry = viewModel::retry,
      onPause = viewModel::toggleFollow,
      arrival = viewModel.arrival,
      tail = tailStatus?.let { status -> { TailRow(status, onResume = viewModel::toggleFollow, onRetry = viewModel::reconnect, podName = { source -> streamName(source, tagged(key), state.byContainer) }, containers = state.byContainer) } },
      reading =
        when {
          state.history -> stringResource(R.string.logs_history_reading, state.store.orEmpty(), window)
          state.previous -> stringResource(R.string.logs_previous_reading, state.shownContainer ?: key.name)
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
          { DockTitle(key.name, listOfNotNull(gone ?: about, some).joinToString(" · "), subtitleColor = if (gone != null) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant) }
        },
      chips = {
        if (!tabs && docked && state.containers.size > 1) {
          if (severalContainers) item(key = "c-all") { allChip() }
          items(state.containers, key = { "c-${it.name}" }) { containerChip(it) }
        }
        // What is gone has no live log to go back to: its history is the screen, not a choice.
        if (state.store != null && !state.gone) {
          item(key = "history") { FilterChip(selected = state.history, onClick = { viewModel.setHistory(!state.history) }, label = { Text(stringResource(R.string.logs_history)) }) }
        }
        if (state.history) {
          items(MetricWindow.entries, key = { "window-$it" }) { w -> FilterChip(selected = w == state.window, onClick = { viewModel.setWindow(w) }, label = { Text(w.label) }) }
        } else {
          // Only a container that restarted has a previous run to read.
          val hasPrevious = state.read.any { it in state.restarted }
          item(key = "previous") {
            FilterChip(selected = state.previous, onClick = { viewModel.setPrevious(!state.previous) }, enabled = hasPrevious || state.previous, label = { Text(stringResource(R.string.logs_previous)) })
          }
        }
        if (podChips && shownPods.size > 1) {
          items(shownPods, key = { "pod-$it" }) { pod ->
            FilterChip(
              selected = state.onlyPod == pod,
              onClick = { viewModel.onlyPod(if (state.onlyPod == pod) null else pod) },
              // A pod whose streams are down says so on its chip, not over the lines of the others.
              leadingIcon = { SourceMark(podState(tailStates, pod), podColor(shownPods.indexOf(pod))) },
              label = { Text(shortPod(pod), fontFamily = Mono) },
            )
          }
        }
        // The pods not followed, after those that are, without a color: a tap follows one.
        if (podChips && !state.history) {
          items(state.allPods.filter { it !in state.pods }, key = { "other-$it" }) { pod ->
            FilterChip(selected = false, onClick = { viewModel.readPod(pod) }, label = { Text(shortPod(pod), fontFamily = Mono) })
          }
        }
      },
    )
    }
    val paneModifier = Modifier.weight(1f).padding(top = if (docked) 0.dp else 8.dp)
    val scope = rememberCoroutineScope()
    val tabText: @Composable (String?, Boolean) -> Unit = { name, mono -> Text(name ?: stringResource(R.string.logs_tab_all), fontFamily = if (name != null && mono) Mono else null, maxLines = 1) }
    when (selector) {
      LogSelector.CHIPS -> pane(paneModifier, state.onlyPod, state.onlyContainer, true)
      LogSelector.TABS -> {
        // One tab a stream, and the log swiped between them.
        val streams = listOf<Pair<String?, String?>>(null to null) + if (tagged(key)) shownPods.flatMap { p -> state.read.map { c -> p to c } } else state.read.map { null to it }
        val pager = rememberPagerState { streams.size }
        LaunchedEffect(tabContainer, streams.size) { streams.indexOfFirst { it.first == null && it.second == tabContainer }.takeIf { it > 0 }?.let { pager.scrollToPage(it) } }
        PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage.coerceAtMost(streams.lastIndex), edgePadding = 8.dp) {
          streams.forEachIndexed { i, (p, c) ->
            Tab(selected = pager.currentPage == i, onClick = { scope.launch { pager.animateScrollToPage(i) } }, text = { tabText(if (p == null && c == null) null else listOfNotNull(p?.let(::shortPod), c).joinToString("/"), true) })
          }
        }
        HorizontalPager(pager, paneModifier, key = { streams.getOrNull(it)?.toString() ?: "$it" }) { page ->
          val (p, c) = streams.getOrElse(page) { null to null }
          pane(Modifier.fillMaxSize(), p, c, false)
        }
      }
      LogSelector.TWO_LEVEL -> {
        // Pods swiped, containers tapped.
        val podTabs = listOf<String?>(null) + if (tagged(key)) shownPods else emptyList()
        val pager = rememberPagerState { podTabs.size }
        if (podTabs.size > 1) {
          PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage.coerceAtMost(podTabs.lastIndex), edgePadding = 8.dp) {
            podTabs.forEachIndexed { i, p -> Tab(selected = pager.currentPage == i, onClick = { scope.launch { pager.animateScrollToPage(i) } }, text = { tabText(p?.let(::shortPod), true) }) }
          }
        }
        if (state.read.size > 1) {
          val containerTabs = listOf<String?>(null) + state.read
          SecondaryScrollableTabRow(selectedTabIndex = containerTabs.indexOf(tabContainer).coerceAtLeast(0), edgePadding = 8.dp) {
            containerTabs.forEach { c -> Tab(selected = tabContainer == c, onClick = { tabContainer = c }, text = { tabText(c, true) }) }
          }
        }
        HorizontalPager(pager, paneModifier, key = { podTabs.getOrNull(it) ?: "all" }) { page -> pane(Modifier.fillMaxSize(), podTabs.getOrNull(page), tabContainer, false) }
      }
      LogSelector.HYBRID -> {
        // Containers as fixed tabs, pods as chips.
        if (state.read.size > 1) {
          val containerTabs = listOf<String?>(null) + state.read
          SecondaryTabRow(selectedTabIndex = containerTabs.indexOf(tabContainer).coerceAtLeast(0)) {
            containerTabs.forEach { c -> Tab(selected = tabContainer == c, onClick = { tabContainer = c }, text = { tabText(c, true) }) }
          }
        }
        pane(paneModifier, state.onlyPod, tabContainer, true)
      }
    }
  }
}


/** A workload's log tags its lines with their pod; a pod's log is its own. */
private fun tagged(key: LogsKey) = key.kind != "Pod"

/** A stream named shortly in the last row: its pod, its container, or both, as its lines are tagged. */
private fun streamName(source: String, tagged: Boolean, byContainer: Boolean): String {
  val stream = LogStream.of(source)
  return listOfNotNull(shortPod(stream.pod).takeIf { tagged || !byContainer }, stream.container?.takeIf { byContainer }).joinToString("/")
}
