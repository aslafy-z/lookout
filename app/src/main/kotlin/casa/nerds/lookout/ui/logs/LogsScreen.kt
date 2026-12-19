package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.ContainerRole

import kotlinx.coroutines.delay
import java.time.Instant
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.DockActions
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import casa.nerds.lookout.ui.components.PickWindowDialog
import casa.nerds.lookout.ui.components.RangeBar
import casa.nerds.lookout.ui.components.windowPhrase
import casa.nerds.lookout.ui.components.PageBack
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.data.toNotice
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

@Composable
fun LogsScreen(key: LogsKey, onBack: () -> Unit, navigate: ((NavKey) -> Unit)? = null) {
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
  val tailStatus = tailStatus(tailStates, paused = !state.follow, lastLineAt = lastLineAt, reconnected = reconnected, now = now, lines = state.lines.isNotEmpty())

  val place = logPlace()
  val docked = place == LogPlace.DOCK
  val pods = if (state.history) state.shownPods else state.allPods
  // The pods chip counts the pods: the line under the name says the kind alone.
  val what = key.kind.takeIf { tagged(key) }
  val run =
    when {
      state.history -> state.store?.let { stringResource(R.string.logs_about_history, it, windowPhrase(state.window)) }
      state.previous -> stringResource(R.string.logs_about_previous)
      else -> null
    }
  // What is read has its own place, the selector: the line under the name says what the page is, and which run.
  val single = state.containers.singleOrNull()?.name ?: state.container.takeIf { state.containers.size <= 1 }
  val about = listOfNotNull(what, key.namespace, single, run).joinToString(" · ")
  // More pods than are followed: which ones are, why, and how to read another, in the list of pods.
  val capped =
    when {
      state.history || state.allPods.size <= state.pods.size -> null
      state.streamCapped -> stringResource(R.string.logs_following_streams, state.pods.size, state.allPods.size, PodLogs.MAX_STREAMS)
      else -> stringResource(R.string.logs_following_some, state.pods.size, state.allPods.size)
    }
  // Why there is no live log to go back to.
  val gone = if (state.gone) stringResource(if (key.kind == "Pod") R.string.logs_gone_pod else R.string.logs_gone_workload, state.store.orEmpty()) else null
  val shownPods = state.shownPods
  val selector = logSelector(place, pods = pods.size, containers = state.containers.size, alone = state.onlyPod != null)
  val picks =
    LogPicks(
      shown = shownPods,
      all = pods,
      only = state.onlyPod,
      history = state.history,
      capped = capped,
      containers = state.containers,
      allContainers = state.allContainers,
      choice = state.shownContainer,
      read = state.read.toSet(),
      podLog = !tagged(key),
      states = tailStates,
      onPod = viewModel::onlyPod,
      onReadPod = viewModel::readPod,
      onContainer = viewModel::showContainer,
    )
  val picker = @Composable { m: Modifier -> SourcePicker(selector, picks, m) }
  // Only a container that restarted has a previous run to read.
  val ranBefore = state.read.filter { it in state.restarted }
  var pickingWindow by rememberSaveable { mutableStateOf(false) }
  val time =
    LogTime(
      now = if (state.history) LogRun.HISTORY else if (state.previous) LogRun.PREVIOUS else LogRun.LIVE,
      window = state.window,
      previous = ranBefore.takeIf { it.isNotEmpty() }?.joinToString(", "),
      store = state.store,
      // What is gone has no live log to go back to: its history is the screen, not a choice.
      live = !state.gone,
      onLive = { viewModel.readRun(LogRun.LIVE) },
      onPrevious = { viewModel.readRun(LogRun.PREVIOUS) },
      onHistory = { w -> viewModel.readRun(LogRun.HISTORY, w) },
      onPickWindow = { pickingWindow = true },
    )
  if (pickingWindow) PickWindowDialog(state.window, onDismiss = { pickingWindow = false }) { w -> viewModel.readRun(LogRun.HISTORY, w) }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    // In the dock the name shares the dock's one header row with the controls.
    if (!docked) {
      BoxWithConstraints(Modifier.fillMaxWidth()) {
        // The selector takes up to most of the row: the name is cut in its middle before a container chip turns into a menu.
        val pickerMax = maxWidth * PANE_PICKER_SHARE
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PageBack(onBack)
          Column(Modifier.weight(1f)) {
            Selectable { Text(key.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
            Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            gone?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.healthWarn) }
          }
          // In a pane reach does not count and the title row has the room: the selector ends it.
          if (place == LogPlace.PANE) picker(Modifier.widthIn(max = pickerMax))
          DockActions()
        }
      }
    }
    val window = windowPhrase(state.window)
    // A pod's lines are told apart by container, a workload's by pod: the color follows what varies most.
    val byPod = shownPods.size > 1 && state.onlyPod == null
    val byContainer = state.byContainer && state.onlyContainer == null
    val tailFixes = clusterFixes(navigate, viewModel::reconnect)
    // Lines held from an earlier visit, when the log could not be opened again: dated, with why, over them.
    StaleStrip(state.heldSince?.let { since -> state.error?.toNotice()?.stale(since) }, clusterFixes(navigate, viewModel::retry))
    // A history keeps its windows one tap away, as a chart does; the clock goes back to live.
    if (state.history && LogRangeDesign.chips) RangeBar(state.window, { w -> viewModel.readRun(LogRun.HISTORY, w) }, back = null, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), hint = false)
    if (LogRangeDesign.topChip && (time.store != null || time.previous != null || !time.live)) RunChip(time, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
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
              sidecar = { l -> state.containers.firstOrNull { it.name == l.container }?.role == ContainerRole.SIDECAR || l.container in MESH_PROXIES },
            )
        },
      modifier = Modifier.weight(1f).padding(top = if (docked) 0.dp else 8.dp),
      exportName = listOf(state.onlyPod ?: key.name, state.shownContainer),
      empty = if (state.history) stringResource(R.string.logs_history_empty, state.store.orEmpty(), window) else null,
      fixes = clusterFixes(navigate, viewModel::retry),
      onPause = viewModel::toggleFollow,
      arrival = viewModel.arrival,
      tail = tailStatus?.let { status -> { TailRow(status, onResume = viewModel::toggleFollow, fixes = tailFixes, podName = { source -> streamName(source, tagged(key), state.byContainer) }, containers = state.byContainer) } },
      selector = if (selector.shown && place != LogPlace.PANE) picker else null,
      time = time,
      onRestart = viewModel::openPrevious,
      // A newer restart may wait while the log is paused: the marker on screen is then not the newest.
      restartLinks = remember(state.lines, state.held) { LogMarker.newestRestarts(state.lines + state.held) },
      reading =
        when {
          state.history -> stringResource(R.string.logs_history_reading, state.store.orEmpty(), window)
          state.previous -> stringResource(R.string.logs_previous_reading, state.shownContainer ?: key.name)
          // The step the log is at: the pods it connects to, one by name.
          state.pods.size > 1 -> pluralStringResource(R.plurals.logs_connecting_pods, state.pods.size, state.pods.size)
          else -> stringResource(R.string.logs_connecting, state.pods.singleOrNull() ?: key.name)
        },
      held = state.held.size,
      // Read back a page at a time as the reader nears the oldest line, a live log only while paused: followed, it keeps its newest lines.
      older =
        LogOlder(
          loading = state.older == Older.LOADING,
          note =
            when (state.older) {
              Older.START ->
                when {
                  state.history -> stringResource(R.string.logs_history_start, window)
                  state.pods.size > 1 && state.onlyPod == null -> stringResource(R.string.logs_top_nodes)
                  else -> stringResource(R.string.logs_top_node)
                }
              Older.CAP -> pluralStringResource(R.plurals.logs_history_cap, state.lines.size, state.lines.size)
              else -> null
            },
          more = if ((state.older == Older.MORE || state.older == Older.LOADING) && !state.follow) viewModel::loadOlder else null,
          failed = olderFailure(state.error, state.older, state.lines.isNotEmpty()),
          retry = viewModel::retryOlder,
          toStart = viewModel::toOldest,
        ),
      head =
        if (!docked) null
        else {
          { DockTitle(key.name, gone ?: about, subtitleColor = if (gone != null) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant) }
        },
    )
  }
}

/** The proxies a service mesh adds to each pod as a regular container: sidecars, though Kubernetes does not mark them so. */
private val MESH_PROXIES = setOf("istio-proxy", "linkerd-proxy")

/** The share of a pane's title row the selector may take: the name keeps the rest. */
private const val PANE_PICKER_SHARE = 0.6f

/** A workload's log tags its lines with their pod; a pod's log is its own. */
private fun tagged(key: LogsKey) = key.kind != "Pod"

/** A stream named shortly in the last row: its pod, its container, or both, as its lines are tagged. */
private fun streamName(source: String, tagged: Boolean, byContainer: Boolean): String {
  val stream = LogStream.of(source)
  return listOfNotNull(shortPod(stream.pod).takeIf { tagged || !byContainer }, stream.container?.takeIf { byContainer }).joinToString("/")
}
