package casa.nerds.lookout.ui.logs

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.DisposableEffect
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.State
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.BoxWithConstraints
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.ui.theme.LookoutColors
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.components.DockActions
import casa.nerds.lookout.ui.components.NotSelectable
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.withContext
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.text.txt

/**
 * How the lines of several sources are tagged: [label] names a line's pod, container or both,
 * [color] tells them apart. What a copy or a file keeps of the tag: the pod with [pods], the
 * container with [containers].
 */
class LogSources(val label: (LogLine) -> String?, val color: @Composable (LogLine) -> Color, val pods: Boolean = true, val containers: Boolean = false)

/**
 * What is past the oldest line of a log read a page at a time: [more] asks for the next page
 * and is null when there is none to ask for, [note] says why or that it is being read. A page
 * that could not be read is [failed], and [retry] asks for it again.
 */
class LogOlder(val loading: Boolean, val note: String?, val more: (() -> Unit)?, val failed: ReadFailure? = null, val retry: (() -> Unit)? = null)

/** The failure of a page of older lines, told at the log's older edge: with no line to keep, the log's room tells it. */
internal fun olderFailure(error: ReadFailure?, older: Older, hasLines: Boolean): ReadFailure? = error.takeIf { older == Older.FAILED && hasLines }

/**
 * The one log view of the app, for kubelet logs, Talos service logs and kernel messages alike.
 * Its controls are one set placed by the window ([LogPlace]): on a phone a bar at the foot of
 * the screen holds the [selector] (the pods and containers to read, given by the screen) over the
 * tools (the filter, the errors chip, the clock of [time], Pause and the Log options menu), over
 * the gesture bar and the keyboard; in a pane the tools stay at the foot and the screen puts its
 * selector in its title row; in the dock everything shares its header row from 1000 dp, and the
 * selector and tools are rows under it below that. The lines get
 * the rest. It opens on the newest line, at the bottom, and new lines keep it there; a reader
 * scrolled up keeps the lines they read in place. A structured line shows its level and message,
 * its fields folded to two lines until tapped. With [older], the log is read back a page at a time
 * as its reader nears the oldest line, or when the filters leave too few lines to scroll. The
 * lines on screen can be copied, shared or saved as a file named from [exportName]. Until the
 * first lines are in, it shows [LogSkeleton] with [reading], what is being read. A failed read
 * says so with a notice ([NoticeView]) with its [fixes] (Retry reads it again). A live log ends
 * with [tail], the row that says how its streams stand; the reader's scroll away from the newest
 * line calls [onPause], and their scroll back to it then calls [onFollow] (not after Pause). A
 * tap on the newest marker of a container's restart opens its previous run ([onRestart]);
 * [restartLinks] are those markers when lines wait out of view (a paused log), else they are
 * found among the lines.
 *
 * In the dock the page has no header of its own: [head] (a [DockTitle]) starts the row of the
 * dock's controls, the row the dock is dragged by.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogPane(
  lines: List<LogLine>,
  filter: String,
  onFilter: (String) -> Unit,
  loading: Boolean,
  error: ReadFailure?,
  follow: Boolean,
  onFollow: (() -> Unit)?,
  modifier: Modifier = Modifier,
  sources: LogSources? = null,
  followEnabled: Boolean = true,
  empty: String? = null,
  reading: String? = null,
  fixes: Map<Fix, () -> Unit> = emptyMap(),
  onPause: (() -> Unit)? = null,
  arrival: StateFlow<Arrival?>? = null,
  tail: (@Composable () -> Unit)? = null,
  older: LogOlder? = null,
  exportName: List<String?> = emptyList(),
  selector: (@Composable (Modifier) -> Unit)? = null,
  time: LogTime? = null,
  onRestart: ((pod: String?, container: String?) -> Unit)? = null,
  restartLinks: Set<Long>? = null,
  head: (@Composable () -> Unit)? = null,
) {
  var errorsOnly by rememberSaveable { mutableStateOf(false) }
  // The filter has the focus.
  var typing by remember { mutableStateOf(false) }
  // JSON and logfmt lines are read into level, message and fields unless the reader asks for raw.
  var raw by rememberSaveable { mutableStateOf(false) }
  // What the last share or save says, for a few seconds over the bar.
  var exported by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
  // Reading the lines apart, filtering and counting run off the main thread; the pane shows the
  // last result until the next one is there.
  val reader = remember { LogReader() }
  // The log and the filters the view shown was worked out for, set with it: what is laid out is theirs once it changes.
  var viewFor by remember { mutableStateOf<Any?>(null) }
  val logNow by rememberUpdatedState(listOf(exportName, followEnabled))
  val view by produceState(LogView.EMPTY, lines, filter, raw, errorsOnly) {
    val worked = withContext(Dispatchers.Default) { reader.view(lines, filter, raw, errorsOnly) }
    viewFor = listOf(filter, raw, errorsOnly, logNow)
    value = worked
  }
  val structured = view.structured
  val errors = view.errors
  val shown = view.shown
  // Taken with the lines shown: the key lambda runs at measure, when a newer view may be out.
  val keys = view.keys
  // Lines that are there but not worked out yet are still loading, not an empty log.
  val pending = view.source !== lines && lines.isNotEmpty()
  val newestFirst = shown.asReversed()
  val newestRestarts = restartLinks ?: remember(shown) { LogMarker.newestRestarts(shown) }
  val timeWidth = timeColumn(remember(shown) { timeChars(shown) })
  // As wide as the longest tag, from a pod's 5 characters to a pod and its container's, cut past LABEL_MAX.
  val labelWidth = timeColumn(remember(shown, sources) { sources?.let { src -> shown.maxOfOrNull { src.label(it)?.length ?: 0 } } ?: 0 }).coerceAtLeast(LABEL_MIN)
  // With animations off (the system's "Remove animations"), arrivals get no tint.
  val motion = animationsOn()
  // A state, not a value: only a line's effect reads it, so a batch recomposes neither the pane nor a line.
  val arrivals = (arrival ?: NO_ARRIVAL).collectAsStateWithLifecycle()
  val arrived = remember(arrivals, motion) { derivedStateOf { arrivals.value.takeIf { motion } } }
  val app = LocalContext.current.applicationContext as LookoutApplication
  // The colors a line's escape codes ask for, or one color for every line: the reader's choice, kept for every log.
  val colors by app.logSettings.colors.collectAsStateWithLifecycle()
  // Long lines wrap, or each keeps one row and the messages scroll sideways together: the reader's choice, kept for every log.
  val wrap by app.logSettings.wrap.collectAsStateWithLifecycle()
  val reach = remember { LineReach() }
  // Other lines (once the filters' lines are in, another log, its previous run), or another way to lay them out: back to their start, the reach learnt anew.
  LaunchedEffect(wrap, viewFor) { reach.reset() }
  val sideways = rememberScrollableState { reach.scrollBy(it) }
  val charPx = monoAdvance()
  val list = rememberLazyListState()
  // The list is laid out from the bottom, so item 0 is the newest line. Lines coming in while
  // the reader is scrolled up shift the indexes by as many: the position is moved with them.
  val newest = remember { mutableStateOf<LogLine?>(null) }
  LaunchedEffect(shown) {
    val before = newest.value
    newest.value = shown.lastOrNull()
    if (before == null || list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
    val at = shown.lastIndexOf(before)
    val added = if (at < 0) 0 else shown.lastIndex - at
    if (added > 0) list.scrollToItem(list.firstVisibleItemIndex + added, list.firstVisibleItemScrollOffset)
  }
  // Why the log is paused: a pause by scrolling ends when the reader scrolls back, one asked with Pause waits for Follow.
  var cause by rememberSaveable { mutableStateOf<PauseCause?>(null) }
  LaunchedEffect(follow) {
    cause = pauseCause(cause, follow)
    if (follow && shown.isNotEmpty()) list.scrollToItem(0)
  }
  // Only the reader's own scroll away from the newest line pauses a followed log: never new lines, a stream or a reconnect.
  // Their scroll back to it, once it rests (the fling after a drag too), follows it again and shows the lines that waited.
  val pause by rememberUpdatedState(onPause)
  val resume by rememberUpdatedState(onFollow)
  val followed by rememberUpdatedState(follow)
  val followable by rememberUpdatedState(onFollow != null && followEnabled)
  if (onPause != null) {
    LaunchedEffect(list) {
      var settle: Job? = null
      list.interactionSource.interactions.collect {
        if (it is DragInteraction.Start) settle?.cancel()
        if (it !is DragInteraction.Stop) return@collect
        if (pausesOnDragEnd(followed, awayFromNewest = list.canScrollBackward)) {
          cause = PauseCause.SCROLLED
          pause?.invoke()
        }
        // One decision a drag: after a frame, so its fling has started and the pause is composed, then once the list rests.
        settle = launch {
          withFrameNanos {}
          snapshotFlow { list.isScrollInProgress }.first { !it }
          if (followsOnSettle(followed, cause, followable, awayFromNewest = list.canScrollBackward)) resume?.invoke()
        }
      }
    }
  }
  val more = older?.more
  if (more != null) {
    val nearOldest by remember { derivedStateOf { list.layoutInfo.let { it.totalItemsCount > 0 && (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - OLDER_AHEAD } } }
    val few = shown.size < OLDER_AHEAD
    LaunchedEffect(nearOldest, few, older.loading, pending) { if ((nearOldest || few) && !older.loading && !pending) more() }
  }

  BoxWithConstraints(modifier) {
  // A phone keeps the message most of the row; the tag is cut in its middle, so a pod and its container's suffix stay.
  val tagWidth = labelWidth.coerceAtMost(if (maxWidth < COMPACT_BELOW) LABEL_MAX_COMPACT else LABEL_MAX)
  val dock = LocalDock.current?.takeIf { !it.expanded && head != null }
  // A structured log keeps a level's room on every line, so the messages start level with each other.
  val levelWidth = timeColumn(LEVEL_CHARS).takeIf { structured && !raw }
  val messagePx = with(LocalDensity.current) { (messageWidth(maxWidth, timeWidth.takeIf { it > 0.dp }, tagWidth.takeIf { sources != null }) - (levelWidth?.plus(COLUMN_GAP) ?: 0.dp)).coerceAtLeast(0.dp).toPx() }
  // Remembered, so a batch of lines leaves the rows shown as they are.
  val noWrap = remember(wrap, messagePx, charPx, levelWidth) { if (wrap) null else NoWrap(reach, messagePx, charPx, pinsColumns(messagePx, charPx), levelWidth) }
  // Another width (a turn, a fold, a pane resized), or columns that start or stop moving, reach another way: back to the start of the lines.
  LaunchedEffect(maxWidth, noWrap?.pinned) { reach.reset() }
  val place = if (dock != null) LogPlace.DOCK else if (LocalPane.current.large) LogPlace.PANE else LogPlace.PHONE
  val following = onFollow != null && followEnabled
  // A wide dock shares its one row with the name and the selector: its tools are as short of room as a small phone's.
  val oneRow = maxWidth >= DOCK_ONE_ROW_FROM
  val tools = logTools(store = time?.store != null, previous = time?.previous != null, live = time == null || time.now == LogRun.LIVE, follows = following, fontScale = LocalDensity.current.fontScale, narrow = maxWidth < CLOCK_IN_MENU_BELOW || dock != null && oneRow)
  // With room, the errors chip says what it counts.
  val long = maxWidth >= COMPACT_BELOW
  val field =
    @Composable { m: Modifier ->
      InsetField(filter, onFilter, m.onFocusChanged { typing = it.isFocused }, placeholder = stringResource(R.string.logs_filter_short), label = stringResource(R.string.logs_filter))
    }
  val menu =
    @Composable {
      // The lines as filtered on screen, oldest first, as a terminal would print them.
      // What pods wrote, not the markers of the log's events.
      val export = { LogExport.text(shown.filter { it.marker == null }, tagged = sources?.pods == true, containers = sources?.containers == true) }
      LogMenu(
        exportName,
        lines = { LogExport.file(shown.filter { it.marker == null }, tagged = sources?.pods == true, containers = sources?.containers == true) },
        copy = export,
        onResult = { text, failed -> exported = text to failed },
        structured = if (structured) !raw else null,
        onStructured = { raw = !raw },
        time = time.takeIf { tools.clockInMenu },
      )
    }
  val pauseButton =
    @Composable {
      if (tools.pause && onFollow != null) BarButton(painterResource(if (follow) R.drawable.ic_pause else R.drawable.ic_follow), stringResource(if (follow) R.string.logs_pause else R.string.logs_follow), {
        if (follow) cause = PauseCause.ASKED
        onFollow()
      }, on = !follow)
    }
  // The filter, the errors chip, the clock, Pause, then the menu last, as in the action bar: the same in every place.
  val toolRow =
    @Composable { fieldModifier: Modifier ->
      field(fieldModifier)
      ErrorsChip(errors, errorsOnly, { errorsOnly = !errorsOnly }, long)
      if (tools.clock && !tools.clockInMenu && time != null) ClockButton(time)
      pauseButton()
      menu()
    }
  val gap = Arrangement.spacedBy(8.dp)
  // Where the newest line sits: at the bottom, over the bar, but at the top of a large pane, as the lines start there.
  val newestEdge = if (LocalPane.current.large) Alignment.TopStart else Alignment.BottomStart
  // What the filters hide is said by the filter: at the foot, but at the top in the dock, whose tools are above the lines.
  val filterEdge = if (dock != null) Alignment.TopStart else Alignment.BottomStart
  // What the last share or save answered, for a few seconds by the menu that did it: over the bar, under the dock's header.
  val notice =
    @Composable {
      exported?.let { (text, failed) ->
        LaunchedEffect(exported) {
          delay(NOTICE_MS)
          exported = null
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      }
    }
  Column(Modifier.fillMaxSize()) {
    if (dock != null && head != null) {
      // The dock is the foot of the window already: its header row, which it is dragged by, holds the controls.
      Row(dock.handle.fillMaxWidth().padding(top = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
        Box(Modifier.weight(if (oneRow) 0.6f else 1f)) { head() }
        if (oneRow) {
          selector?.invoke(Modifier.weight(1f, fill = false))
          toolRow(Modifier.weight(0.8f))
          // The log's controls, then the window's: a hairline between them.
          VerticalDivider(Modifier.height(24.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        Row { DockActions() }
      }
      if (!oneRow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = gap) {
          selector?.invoke(Modifier.fillMaxWidth())
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) { toolRow(Modifier.weight(1f)) }
        }
      }
      notice()
    }
    Box(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
      when (logBody(failed = error != null, reading = loading || pending || older?.loading == true, empty = shown.isEmpty(), hidden = lines.isNotEmpty(), olderFailed = older?.failed != null)) {
        LogBody.FAILED -> error?.let { NoticeView(it.toNotice(), Modifier.padding(16.dp), fixes = fixes) }
        LogBody.READING -> LogSkeleton(reading ?: stringResource(R.string.logs_reading))
        // A live log with no line yet says so in its last row ("Live · no lines yet"), not in a sentence over it; where the newest line would be.
        LogBody.EMPTY -> Box(Modifier.fillMaxSize(), contentAlignment = newestEdge) { if (tail != null) tail() else Text(empty ?: stringResource(R.string.logs_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        // Lines are there, and the filters hide every one: said over the last row, or a live log would read as quiet.
        LogBody.HIDDEN ->
          Box(Modifier.fillMaxSize(), contentAlignment = filterEdge) {
            Column {
              Text(stringResource(R.string.logs_none_match), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
              older?.failed?.let { OlderFailed(it, fixes, older.retry, Modifier.padding(horizontal = 16.dp)) }
              tail?.invoke()
            }
          }
        LogBody.LINES ->
          // One selection for the log: it runs across lines.
          Selectable(Modifier.fillMaxSize()) {
            LazyColumn(
              state = list,
              // Unwrapped, a sideways drag anywhere on the lines moves every message; a drag up or down still scrolls the log.
              modifier = Modifier.fillMaxSize().testTag(LOG_LINES).scrollable(sideways, Orientation.Horizontal, enabled = noWrap != null),
              reverseLayout = true,
              // On a large screen a log shorter than its pane starts at its top, under the title.
              verticalArrangement = if (LocalPane.current.large) Arrangement.Top else Arrangement.Bottom,
              // The newest line sits right over the bar.
              contentPadding = PaddingValues(vertical = 8.dp),
            ) {
              // Laid out from the bottom, so this comes after the newest line.
              // The row says how the streams stand; a selection of lines runs past it.
              if (tail != null) item(key = "tail") { NotSelectable { tail() } }
              // Keyed on the line: as lines come, a row keeps its line, and its fade runs on.
              // Only the newest restart of a container opens its run before: the kubelet keeps that one alone.
              itemsIndexed(newestFirst, key = { i, _ -> keys[keys.lastIndex - i] }) { _, line -> Line(line, sources, timeWidth, tagWidth, arrived, noWrap, colors, onRestart?.takeIf { line.seq in newestRestarts }) }
              // Laid out from the bottom, so this comes above the oldest line.
              if (older != null) {
                item(key = "older") {
                  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    // Older lines come in at this edge: the spinner is where they will show.
                    if (older.loading) Reading(stringResource(R.string.logs_older_reading))
                    older.note?.let { NotSelectable { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    older.failed?.let { NotSelectable { OlderFailed(it, fixes, older.retry) } }
                  }
                }
              }
            }
          }
      }
    }
    if (place != LogPlace.DOCK) {
      notice()
      LogBarFrame {
        // While the filter is typed in, the keyboard takes the room: the tools stay, the pods and containers wait.
        if (place == LogPlace.PHONE && !(typing && WindowInsets.isImeVisible)) selector?.invoke(Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) { toolRow(Modifier.weight(1f)) }
      }
    }
  }
  }
}

/** The width of a line's tag: a pod's 5 characters at least, a pod and a long container name cut in the middle at the most. */
private val LABEL_MIN = 48.dp
private val LABEL_MAX = 112.dp
private val LABEL_MAX_COMPACT = 96.dp

/** Below this width of pane, a phone's, the tag column is held to [LABEL_MAX_COMPACT]. */
private val COMPACT_BELOW = 600.dp

/** From this width a dock holds its name, the selector, the tools and its own controls on one row, the name and the filter still readable. */
private val DOCK_ONE_ROW_FROM = 1000.dp

/** What the lines area of a [LogPane] shows. */
internal enum class LogBody {
  FAILED,
  READING,
  EMPTY,

  /** There are lines, and the filters hide them all. */
  HIDDEN,
  LINES,
}

/**
 * What the lines area shows: a failure with no line to keep, the skeleton while lines are read
 * (the first ones, or older ones the filter needs), the empty answer, lines all [hidden] by the
 * filters, or the lines.
 */
internal fun logBody(failed: Boolean, reading: Boolean, empty: Boolean, hidden: Boolean = false, olderFailed: Boolean = false): LogBody =
  when {
    !empty -> LogBody.LINES
    // A page of older lines that failed is told at the older edge, or under "no line matches": the lines stay.
    failed && !olderFailed -> LogBody.FAILED
    reading -> LogBody.READING
    hidden -> LogBody.HIDDEN
    else -> LogBody.EMPTY
  }

/** A page of older lines that could not be read: its [retry] asks for that page again, the screen's other [fixes] mend its cause. */
@Composable
private fun OlderFailed(failure: ReadFailure, fixes: Map<Fix, () -> Unit>, retry: (() -> Unit)?, modifier: Modifier = Modifier) {
  NoticeView(failure.toNotice(Scope.SECTION).copy(title = txt(R.string.logs_older_failed)), modifier, fixes = (fixes - Fix.RETRY) + retry?.let { mapOf(Fix.RETRY to it) }.orEmpty())
}

/**
 * A log on its first read: [reading] with its spinner, then a screen of still placeholder lines
 * in the shape of the log (a time, a message of some length), so the area is not blank and the
 * lines land where the placeholders were.
 */
@Composable
private fun LogSkeleton(reading: String) {
  val bar = MaterialTheme.colorScheme.surfaceContainerHigh
  Column(Modifier.fillMaxSize().clipToBounds().clearAndSetSemantics { contentDescription = reading }.padding(top = 8.dp)) {
    Reading(reading, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    SKELETON_WIDTHS.forEach { width ->
      Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(56.dp).height(8.dp).background(bar, Corners.pill))
        Box(Modifier.fillMaxWidth(width).height(8.dp).background(bar, Corners.pill))
      }
    }
  }
}

/** The lengths of the placeholder messages, as a share of the row: uneven, as a log is. */
private val SKELETON_WIDTHS = listOf(0.9f, 0.55f, 0.75f, 0.4f, 0.85f, 0.65f, 0.3f, 0.8f, 0.5f, 0.7f, 0.95f, 0.45f, 0.6f, 0.35f, 0.85f, 0.5f, 0.75f, 0.6f, 0.4f, 0.9f, 0.55f, 0.7f, 0.3f, 0.8f, 0.65f, 0.45f, 0.9f, 0.5f, 0.75f, 0.35f)

/** The test tag of a log's lines, which a test scrolls. */
const val LOG_LINES = "log_lines"

/** The longest time of [lines], in characters: a clock, or a clock with its day. */
internal fun timeChars(lines: List<LogLine>): Int = lines.maxOfOrNull { it.time?.length ?: 0 } ?: 0

/**
 * The width of the time column: [chars] digits of the time's Mono type, measured, so the
 * longest time stays on one line at any font scale.
 */
@Composable
private fun timeColumn(chars: Int): Dp {
  val measurer = rememberTextMeasurer()
  val style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)
  val density = LocalDensity.current
  return remember(chars, style, density) { with(density) { measurer.measure("0".repeat(chars), style, softWrap = false).size.width.toDp() } }
}

/** The width of one character of the lines' Mono type at this font scale. */
@Composable
private fun monoAdvance(): Float {
  val measurer = rememberTextMeasurer()
  val style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)
  val density = LocalDensity.current
  return remember(style, density) { measurer.measure("0".repeat(ADVANCE_SAMPLE), style, softWrap = false).size.width.toFloat() / ADVANCE_SAMPLE }
}

/** The room above and under the text of a line's row. */
private val ROW_PADDING = 4.dp

/** How many characters are measured for [monoAdvance], so rounding to a pixel is spread over them. */
private const val ADVANCE_SAMPLE = 100

/**
 * How the lines are laid out when they do not wrap: each message on one row, moved by [reach],
 * in a column [widthPx] wide, [charPx] a character, so a line can tell whether it runs past it;
 * the time, tag and level stay in place while [pinned], else they move with the message. The
 * level takes [levelWidth] on every line of a structured log.
 */
private class NoWrap(val reach: LineReach, val widthPx: Float, val charPx: Float, val pinned: Boolean, val levelWidth: Dp?)

/** Whether the system's animations are on (an animator duration scale above 0), followed while shown: the setting can change with the screen open. */
@Composable
private fun animationsOn(): Boolean {
  val resolver = LocalContext.current.contentResolver
  val read = { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
  var on by remember(resolver) { mutableStateOf(read()) }
  DisposableEffect(resolver) {
    val observer =
      object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
          on = read()
        }
      }
    resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
    onDispose { resolver.unregisterContentObserver(observer) }
  }
  return on
}

/** The arrivals of a log that has none to tell. */
private val NO_ARRIVAL: StateFlow<Arrival?> = MutableStateFlow(null)

/** How long the result of a share or a save stays over the bar. */
private const val NOTICE_MS = 4_000L

/** How many lines before the oldest one the next page is asked for. */
private const val OLDER_AHEAD = 40

@Composable
private fun Line(line: LogLine, sources: LogSources?, timeWidth: Dp, labelWidth: Dp, arrived: State<Arrival?>, noWrap: NoWrap?, colors: Boolean, onRestart: ((String?, String?) -> Unit)?) {
  line.marker?.let { return MarkerLine(line, it, sources, timeWidth, onRestart) }
  // Open, a structured line shows all its fields; unwrapped, a line also shows whole, wrapped, until tapped again. Folded again when the lines wrap or stop wrapping.
  var open by remember(noWrap == null) { mutableStateOf(false) }
  val sliding = noWrap?.takeIf { !open }
  val whole = sliding == null
  val opens = line.fields.isNotEmpty() || noWrap != null && (open || runsPast(line, noWrap.charPx, noWrap.widthPx, levelApart = noWrap.levelWidth != null))
  // A line that just came while followed: a tint that fades, the same for its whole batch, so the log's pace
  // shows. It is watched, not read in composition, and drawn, so a batch recomposes no line.
  val fade = remember(line) { Animatable(0f) }
  LaunchedEffect(line) {
    snapshotFlow { arrived.value?.takeIf { line in it } }
      .filterNotNull()
      .distinctUntilChanged { a, b -> a.id == b.id }
      .collectLatest { arrival ->
        // A row that comes into view after its batch came fades from where the batch is now.
        val left = Arrivals.FADE_MS - (SystemClock.uptimeMillis() - arrival.at)
        if (left <= 0) return@collectLatest
        fade.snapTo(left.toFloat() / Arrivals.FADE_MS)
        fade.animateTo(0f, tween(left.toInt()))
      }
  }
  val tint = MaterialTheme.colorScheme.surfaceContainerHighest
  val error = line.isError
  val ink = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
  val palette = LookoutTheme.colors
  // Built once per line shown (and theme), never at each recomposition: the codes were read where the line was made.
  val styled = if (colors && line.styles.isNotEmpty()) remember(line, palette, error) { styledText(line.text, line.styles, palette, washes = !error) } else null
  val time = @Composable { if (line.time != null) Text(line.time, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, maxLines = 1, softWrap = false, modifier = Modifier.width(timeWidth)) }
  val tag =
    @Composable {
      sources?.label(line)?.let { label ->
        Text(label, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = sources.color(line), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.width(labelWidth))
      }
    }
  val level = @Composable { line.level?.let { Text(it.uppercase().take(LEVEL_CHARS), fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = levelColor(it, ink)) } }
  val message =
    @Composable { m: Modifier, leveled: Boolean ->
      Column(m) {
        if (leveled && line.level != null || line.text.isNotEmpty()) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (leveled) level()
            if (styled != null) Text(styled, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = ink, softWrap = whole)
            else if (line.text.isNotEmpty()) Text(line.text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = ink, softWrap = whole)
          }
        }
        if (line.fields.isNotEmpty()) {
          Text(
            line.fieldText,
            fontFamily = Mono,
            style = MaterialTheme.typography.labelSmall,
            color = if (error) ink else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) Int.MAX_VALUE else if (whole) 2 else 1,
            softWrap = whole,
            overflow = if (whole) TextOverflow.Ellipsis else TextOverflow.Clip,
          )
        }
      }
    }
  val cut = MaterialTheme.colorScheme.outlineVariant
  Row(
    Modifier.fillMaxWidth()
      .background(if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLowest)
      .drawBehind { if (fade.value > 0f) drawRect(tint, alpha = fade.value) }
      .clickable(enabled = opens, onClickLabel = stringResource(if (open) R.string.logs_line_fold else R.string.logs_line_whole)) { open = !open }
      // Unwrapped, a message runs to the edge of the log, where it is cut.
      .padding(start = ROW_START, end = if (whole) ROW_START else 0.dp, top = ROW_PADDING, bottom = ROW_PADDING),
    horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP),
  ) {
    // Unwrapped, what moves is laid out on one row and only its part in the column shows, cut by a hairline once scrolled.
    val moves = { m: Modifier ->
      sliding?.let { s ->
        // Drawn past the row's padding, so the hairlines of the rows join into one line.
        m.drawWithContent {
          drawContent()
          if (s.reach.offset > 0f) drawRect(cut, topLeft = Offset(0f, -ROW_PADDING.toPx()), size = Size(1.dp.toPx(), size.height + 2 * ROW_PADDING.toPx()))
        }.clipToBounds().slides(s.reach, end = ROW_START)
      } ?: m
    }
    // What moves is laid out left to right, as the lines read, so it opens on their start in any locale.
    val ltr = @Composable { content: @Composable () -> Unit -> CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content) }
    if (sliding != null && !sliding.pinned) {
      // Too narrow to keep the time and tag in place: they move with the message, as in a terminal.
      ltr {
        Row(moves(Modifier.weight(1f)), horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP)) {
          time()
          tag()
          sliding.levelWidth?.let { Box(Modifier.width(it)) { level() } }
          message(Modifier, sliding.levelWidth == null)
        }
      }
    } else {
      time()
      tag()
      // Kept in place with the time and the tag, so a line scrolled sideways keeps its level.
      if (sliding != null) sliding.levelWidth?.let { Box(Modifier.width(it)) { level() } } ?: level()
      if (sliding != null) ltr { message(moves(Modifier.weight(1f)), false) } else message(Modifier.weight(1f), true)
    }
  }
}

/**
 * A marker among the lines: a pod that joined, left (and why) or whose container restarted, a
 * replay shown whole, at its time, in the pod's color, quieter than a line. Read whole by a screen
 * reader, which hears the pod's whole name and its container's. The marker of a restart opens
 * the run before it on a tap ([onRestart]), which its end says in the accent.
 */
@Composable
private fun MarkerLine(line: LogLine, marker: LogMarker, sources: LogSources?, timeWidth: Dp, onRestart: ((String?, String?) -> Unit)?) {
  val pod = listOfNotNull(line.source, line.container).joinToString("/")
  val name = sources?.label?.invoke(line) ?: line.container ?: pod
  val text =
    when (marker) {
      LogMarker.Joined -> stringResource(R.string.logs_marker_joined, name)
      is LogMarker.Left -> stringResource(R.string.logs_marker_left, name, leftWhy(marker.end))
      is LogMarker.Restarted -> stringResource(R.string.logs_marker_restarted, name, marker.attempt)
      LogMarker.Replayed -> stringResource(R.string.logs_marker_replayed)
    }
  val described =
    when (marker) {
      LogMarker.Joined -> stringResource(R.string.logs_marker_joined_described, pod, line.time.orEmpty())
      is LogMarker.Left ->
        line.container?.let { c -> stringResource(R.string.logs_marker_left_container_described, c, line.source.orEmpty(), leftWhy(marker.end), line.time.orEmpty()) }
          ?: stringResource(R.string.logs_marker_left_described, pod, leftWhy(marker.end), line.time.orEmpty())
      is LogMarker.Restarted ->
        line.container?.let { c -> stringResource(R.string.logs_marker_restarted_container_described, c, line.source.orEmpty(), marker.attempt, line.time.orEmpty()) }
          ?: stringResource(R.string.logs_marker_restarted_described, pod, marker.attempt, line.time.orEmpty())
      LogMarker.Replayed -> stringResource(R.string.logs_marker_replayed_described, line.time.orEmpty())
    }
  val opens = onRestart.takeIf { marker is LogMarker.Restarted }
  val openLabel = stringResource(R.string.logs_marker_open_previous)
  NotSelectable {
    Row(
      Modifier.fillMaxWidth()
        .then(if (opens != null) Modifier.clickable(onClickLabel = stringResource(R.string.logs_marker_open_previous_described)) { opens(line.source, line.container) }.heightIn(min = 48.dp) else Modifier)
        // The tap keeps its action and label: only the text is replaced by the whole sentence.
        .clearAndSetSemantics { contentDescription = described }
        .padding(horizontal = 16.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(line.time.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, maxLines = 1, softWrap = false, modifier = Modifier.width(timeWidth))
      Text(text, style = MaterialTheme.typography.labelSmall, color = sources?.color?.invoke(line) ?: MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
      if (opens != null) Text(openLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false)
    }
  }
}

@Composable
private fun leftWhy(end: TailEnd): String =
  when (end) {
    TailEnd.Deleted -> stringResource(R.string.logs_marker_deleted)
    TailEnd.Closed -> stringResource(R.string.logs_marker_ended)
    is TailEnd.Exited -> end.code?.let { stringResource(R.string.logs_marker_exited_code, it) } ?: stringResource(R.string.logs_marker_exited)
  }

/**
 * [text] with the [runs] its codes styled, in the theme's ANSI colors ([palette]): a color, the
 * faint text for dim, the semibold cut for bold, italic, underline, and the faint wash of a
 * background where [washes] (not on an error line, whose fill already says the most).
 */
internal fun styledText(text: String, runs: List<AnsiRun>, palette: LookoutColors, washes: Boolean): AnnotatedString =
  buildAnnotatedString {
    append(text)
    for (run in runs) {
      val s = run.style
      val color = palette.ansi.getOrNull(s.fg) ?: if (s.dim) palette.textTertiary else Color.Unspecified
      val background = if (washes) palette.ansiWash.getOrNull(s.bg) ?: Color.Unspecified else Color.Unspecified
      addStyle(
        SpanStyle(
          color = color,
          background = background,
          fontWeight = if (s.bold) FontWeight.SemiBold else null,
          fontStyle = if (s.italic) FontStyle.Italic else null,
          textDecoration = if (s.underline) TextDecoration.Underline else null,
        ),
        run.start,
        run.end,
      )
    }
  }

@Composable
private fun levelColor(level: String, otherwise: Color): Color =
  when (level.lowercase()) {
    "warn", "warning" -> LookoutTheme.colors.healthWarn
    "info" -> LookoutTheme.colors.healthOk
    "debug", "trace" -> LookoutTheme.colors.textTertiary
    else -> otherwise
  }
