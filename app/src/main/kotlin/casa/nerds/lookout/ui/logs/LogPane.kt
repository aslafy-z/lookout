package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.ui.components.EmptyNote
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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import casa.nerds.lookout.navigation.rememberFindFocus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import casa.nerds.lookout.ui.components.rememberToday
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.NotSelectable
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.withContext
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.text.dayOf
import casa.nerds.lookout.text.txt
import kotlin.math.abs

/**
 * How the lines of several sources are told apart: [label] names a line's pod, container or both,
 * [color] is its source's, and a [sidecar]'s lines draw a dashed bar and recede. What a copy or a
 * file keeps of the source: the pod with [pods], the container with [containers].
 */
class LogSources(val label: (LogLine) -> String?, val color: @Composable (LogLine) -> Color, val pods: Boolean = true, val containers: Boolean = false, val sidecar: (LogLine) -> Boolean = { false })

/**
 * What is past the oldest line of a log read back a page at a time: [more] asks for the next page
 * and is null when there is none to ask for, [note] says why or that it is being read. A page
 * that could not be read is [failed], and [retry] asks for it again. [toStart] reads back to the
 * start of what the source gives, or as many lines as the log holds, for a jump to the oldest line,
 * and says whether lines are read for it.
 */
class LogOlder(val loading: Boolean, val note: String?, val more: (() -> Unit)?, val failed: ReadFailure? = null, val retry: (() -> Unit)? = null, val toStart: (() -> Boolean)? = null)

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
 * found among the lines. A marker of skipped lines says what [holes] tells of them, and a tap on
 * it asks for them ([onFill]), pausing a followed log as a scroll does. Paused, Follow counts the
 * [held] lines that wait. "Oldest line", at the end of the menu, goes to the top of the lines,
 * pausing a followed log as a scroll does, and stays there while [older] reads back to the start
 * of the source ([LogOlder.toStart]); a log that is not followed (a previous run, a history) has
 * a square to its newest line while the reader is away from it.
 *
 * Other filters leave the line in the middle of the screen where it was. While they hide lines, a
 * tap on a line offers the ones around it: the filters are put aside and the line stands in the
 * middle of the log, marked, with the way back to them over the tools.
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
  holes: Map<Long, HoleLook> = emptyMap(),
  onFill: ((LogLine) -> Unit)? = null,
  head: (@Composable () -> Unit)? = null,
  held: Int = 0,
) {
  // One list while the lines are the same: a caller that filters its lines makes a new, equal one at each recomposition,
  // which starts no work below and must not count as lines still to work out.
  val given = remember(lines) { lines }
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
  var viewFor by remember { mutableStateOf<List<Any?>?>(null) }
  val thisLog = listOf(exportName, followEnabled)
  val logNow by rememberUpdatedState(thisLog)
  val list = rememberLazyListState()
  // The filters the reader left to see the lines around one, until they set others or follow the log again.
  var aside by remember(thisLog) { mutableStateOf<PutAside?>(null) }
  // The line to show in the middle once the view is of these filters, and the line picked while they hide others.
  var goal by remember(thisLog) { mutableStateOf<PutAside?>(null) }
  var picked by remember(thisLog) { mutableStateOf<Long?>(null) }
  // The line whose place other filters keep, and how far its foot is from the newest edge.
  var kept by remember { mutableStateOf<Pair<Long, Int>?>(null) }
  val view by produceState(LogView.EMPTY, given, filter, raw, errorsOnly, sources) {
    val worked = withContext(Dispatchers.Default) { reader.view(given, filter, raw, errorsOnly, runKey = sources?.label) }
    val next = listOf(filter, raw, errorsOnly, logNow)
    val wanted = goal?.takeIf { it.filter == filter && it.errorsOnly == errorsOnly }
    if (wanted != null) {
      kept = wanted.seq to list.layoutInfo.let { (it.viewportStartOffset + it.viewportEndOffset) / 2 }
      goal = null
    } else if (goal == null && viewFor != next && viewFor?.last() == logNow && list.canScrollBackward) kept = middleLine(list, value)
    viewFor = next
    value = worked
  }
  val structured = view.structured
  val errors = view.errors
  val shown = view.shown
  // Taken with the lines shown: the key lambda runs at measure, when a newer view may be out.
  val keys = view.keys
  val looks = view.looks
  // Lines that are there but not worked out yet are still loading, not an empty log.
  val pending = view.source !== given && given.isNotEmpty()
  val newestFirst = shown.asReversed()
  val newestRestarts = restartLinks ?: remember(shown) { LogMarker.newestRestarts(shown) }
  val longestTime = remember(shown) { timeChars(shown) }
  // The day rules and the pinned rule name days against today, which changes at midnight.
  val zone = remember { java.time.ZoneId.systemDefault() }
  val today = rememberToday(zone)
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
  // What the reader opened or folded, by line: it stays as lines come and rows scroll away, until the lines wrap or stop wrapping.
  val opened = remember { mutableStateMapOf<Long, Boolean>() }
  LaunchedEffect(wrap) { opened.clear() }
  val sideways = rememberScrollableState { reach.scrollBy(it) }
  val charPx = monoAdvance()
  // A line that opens or folds away from the newest one grows or shrinks downward: the list scrolls by its change. At the newest line, it stays there.
  val scope = rememberCoroutineScope()
  val keepTop: (Int) -> Unit = { change -> if (change != 0 && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0)) scope.launch { list.scrollBy(change.toFloat()) } }
  // The list is laid out from the bottom, so item 0 is the newest line. Lines coming in while
  // the reader is scrolled up shift the indexes by as many: the position is moved with them.
  val newest = remember { mutableStateOf<LogLine?>(null) }
  val afterNewest = if (tail != null) 1 else 0
  LaunchedEffect(shown, kept) {
    val before = newest.value
    newest.value = shown.lastOrNull()
    val place = kept
    if (place != null) {
      val row = rowOf(place.first, view.source, shown)
      if (row != null) list.scrollToItem(afterNewest + shown.lastIndex - row, -place.second)
      kept = null
      return@LaunchedEffect
    }
    if (before == null || list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
    val at = shown.lastIndexOf(before)
    val added = if (at < 0) 0 else shown.lastIndex - at
    if (added > 0) list.scrollToItem(list.firstVisibleItemIndex + added, list.firstVisibleItemScrollOffset)
  }
  // Why the log is paused: a pause by scrolling ends when the reader scrolls back, one asked with Pause waits for Follow.
  var cause by rememberSaveable { mutableStateOf<PauseCause?>(null) }
  // After a jump to the oldest line the list stays at its top until the older lines read for it are in, the reader drags or the log follows again.
  var atOldest by remember { mutableStateOf(false) }
  // Whether the jump waits for a read back, and whether that read has started (shown as loading).
  var awaitRead by remember { mutableStateOf(false) }
  var readSeen by remember { mutableStateOf(false) }
  LaunchedEffect(follow) {
    cause = pauseCause(cause, follow)
    if (follow) {
      atOldest = false
      aside = null
    }
    if (follow && shown.isNotEmpty()) list.scrollToItem(0)
  }
  LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) atOldest = false } }
  // Laid out from the bottom: the last item is the row over the oldest line, else that line.
  val items = shown.size + (if (tail != null) 1 else 0) + (if (older != null) 1 else 0)
  val olderLoading = older?.loading == true
  LaunchedEffect(atOldest, items, olderLoading, pending, older?.note, older?.failed) {
    if (!atOldest) return@LaunchedEffect
    if (olderLoading) readSeen = true
    if (shown.isNotEmpty()) list.scrollToItem(items - 1)
    // Done once the read was seen on its way and is over, or the top says why nothing more comes (a read over within a frame).
    val told = older?.note != null || older?.failed != null
    if (!awaitRead || (readSeen || told) && !olderLoading && !pending) atOldest = false
  }
  val away by remember { derivedStateOf { list.canScrollBackward } }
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
  // Sparse lines show their full time and no rule (SparseTime), the whole log at once. Decided anew for each log and
  // set of filters (viewFor), once the list rests: from the lines at its top, or the newest ones at the newest line.
  // Until then, from the newest ones.
  var decided by remember { mutableStateOf<Pair<Any?, Boolean>?>(null) }
  val showsSparse = decided?.takeIf { it.first == viewFor }?.second ?: remember(shown) { SparseTime.way(shown, top = null, current = null) } ?: false
  val viewNow by rememberUpdatedState(view)
  val tailRows by rememberUpdatedState(if (tail != null) 1 else 0)
  val ruleHeight by rememberUpdatedState(pinnedRuleHeight())
  LaunchedEffect(list) {
    snapshotFlow {
      if (list.isScrollInProgress) return@snapshotFlow null
      val info = list.layoutInfo
      val v = viewNow
      // Away from the newest line, the line at the top (the one the pinned rule names), the same row whichever way the time shows.
      val top = if (list.canScrollBackward) topRow(info.visibleItemsInfo, (info.viewportEndOffset - ruleHeight).toInt()) { it in v.rows } else null
      Triple(v to viewFor, top?.let { v.rows[it.key] }, top?.let { it.key to it.offset })
    }
      .filterNotNull()
      .collect { (forView, topLine, anchor) ->
        val (v, log) = forView
        val current = decided?.takeIf { it.first == log }?.second
        val showed = current ?: SparseTime.way(v.shown, top = null, current = null) ?: false
        val next = SparseTime.way(v.shown, topLine, current) ?: return@collect
        decided = log to next
        if (next == showed) return@collect
        // The top line stays where it was: once laid out the other way, the list scrolls by how far it moved.
        val (key, foot) = anchor ?: return@collect
        try {
          withFrameNanos {}
          withFrameNanos {}
          // A reader who scrolls meanwhile has moved on from that line.
          if (list.isScrollInProgress) return@collect
          if (keepFoot(list.layoutInfo.visibleItemsInfo, key, foot) == null) {
            val laid = viewNow
            val at = laid.rows[key] ?: return@collect
            list.scrollToItem(tailRows + laid.shown.lastIndex - at)
            withFrameNanos {}
          }
          keepFoot(list.layoutInfo.visibleItemsInfo, key, foot)?.let { if (it != 0f) list.scrollBy(it) }
        } catch (e: CancellationException) {
          // A drag takes the list from the scroll that puts the line back: the effect goes on.
          currentCoroutineContext().ensureActive()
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
  val dock = LocalDock.current?.takeIf { !it.expanded && head != null }
  // A row holds this many characters between the gutters; where it holds enough, every line shows its full time.
  val rowChars = with(LocalDensity.current) { if (charPx > 0f) ((maxWidth - ROW_START * 2).toPx() / charPx).toInt() else 0 }
  val full = fullTime(rowChars, showsSparse)
  val frame = remember(charPx, rowChars, full, longestTime) { LineFrame(charPx, rowChars, full, timeColumnChars(full, longestTime)) }
  // A structured log keeps a level's room on every line, so the messages start level with each other.
  val levelChars = (LEVEL_CHARS + 1).takeIf { structured && !raw }
  val messagePx = with(LocalDensity.current) { ((maxWidth - ROW_START).toPx() - (frame.prefixChars + (levelChars ?: 0)) * charPx).coerceAtLeast(0f) }
  // Remembered, so a batch of lines leaves the rows shown as they are.
  val noWrap = remember(wrap, messagePx, charPx, levelChars) { if (wrap) null else NoWrap(reach, messagePx, charPx, pinsColumns(messagePx, charPx), levelChars != null) }
  // Another width (a turn, a fold, a pane resized), or columns that start or stop moving, reach another way: back to the start of the lines.
  LaunchedEffect(maxWidth, noWrap?.pinned) { reach.reset() }
  val place = if (dock != null) LogPlace.DOCK else if (LocalPane.current.large) LogPlace.PANE else LogPlace.PHONE
  val following = onFollow != null && followEnabled
  // A wide dock shares its one row with the name and the selector: its tools are as short of room as a small phone's.
  val oneRow = maxWidth >= DOCK_ONE_ROW_FROM
  val tools = logTools(follows = following, lines = shown.isNotEmpty())
  // The top of the lines: a followed log pauses as a scroll pauses it, and the source is read back to its start.
  val toOldest = {
    cause = pauseOnJump(follow && following, cause)
    if (follow && following) pause?.invoke()
    readSeen = false
    awaitRead = older?.toStart?.invoke() == true
    atOldest = true
  }
  // The filters the reader sets take the place of the ones put aside.
  val filterBy = { text: String, errors: Boolean ->
    aside = null
    goal = null
    picked = null
    onFilter(text)
    errorsOnly = errors
  }
  // The lines around one the filters left: a followed log pauses as a scroll pauses it, and the line stands in the middle.
  val toAround = { line: LogLine ->
    cause = pauseOnJump(follow && following, cause)
    if (follow && following) pause?.invoke()
    val left = PutAside(filter, errorsOnly, line.seq)
    filterBy("", false)
    aside = left
    goal = PutAside("", false, line.seq)
  }
  val around = toAround.takeIf { filter.isNotBlank() || errorsOnly }
  // Lines read at a marker push the ones above it up: the log pauses as a scroll pauses it.
  val fill: ((LogLine) -> Unit)? =
    onFill?.let { ask ->
      { line ->
        cause = pauseOnJump(follow && following, cause)
        ask(line)
      }
    }
  // With room, the errors chip says what it counts.
  val long = maxWidth >= LONG_ERRORS_FROM
  val field =
    @Composable { m: Modifier ->
      InsetField(filter, { filterBy(it, errorsOnly) }, m.focusRequester(rememberFindFocus()).onFocusChanged { typing = it.isFocused }, placeholder = stringResource(R.string.logs_filter_short), label = stringResource(R.string.logs_filter))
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
        oldest = toOldest,
      )
    }
  val pauseButton =
    @Composable {
      if (tools.pause && onFollow != null) {
        if (follow) {
          BarButton(painterResource(R.drawable.ic_pause), stringResource(R.string.logs_pause), {
            cause = PauseCause.ASKED
            onFollow()
          })
        } else FollowButton(held, onFollow)
      }
      // Not followed: the way to the newest line, quiet, as the row over the lines has the way back to live.
      if (tools.newest) BarButton(painterResource(R.drawable.ic_follow), stringResource(R.string.logs_newest), {
        atOldest = false
        scope.launch { list.scrollToItem(0) }
      }, enabled = away)
    }
  // The filter, the errors chip, Pause, then the menu last, as in the action bar: the same in every place.
  val toolRow =
    @Composable { fieldModifier: Modifier ->
      field(fieldModifier)
      ErrorsChip(errors, errorsOnly, { filterBy(filter, !errorsOnly) }, long)
      pauseButton()
      menu()
    }
  val gap = Arrangement.spacedBy(8.dp)
  // Where the newest line sits: at the bottom, over the bar, but at the top of a large pane, as the lines start there.
  val newestEdge = if (LocalPane.current.large) Alignment.TopStart else Alignment.BottomStart
  // What the filters hide is said by the filter: at the foot, but at the top in the dock, whose tools are above the lines.
  val filterEdge = if (dock != null) Alignment.TopStart else Alignment.BottomStart
  // The way back to the filters put aside, and what the last share or save answered, for a few seconds by the menu that did it: over the bar, under the dock's header.
  val notice: @Composable () -> Unit = {
    aside?.let { left ->
      TextButton({
        filterBy(left.filter, left.errorsOnly)
        goal = left
      }, Modifier.padding(horizontal = 4.dp)) { Text(stringResource(R.string.logs_around_back)) }
    }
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
    // What is read, over the lines; nothing while there is nothing to choose.
    if (time?.choice == true) RunRow(time, Modifier.fillMaxWidth())
    Box(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
      when (logBody(failed = error != null, reading = loading || pending || older?.loading == true, empty = shown.isEmpty(), hidden = given.isNotEmpty(), olderFailed = older?.failed != null)) {
        LogBody.FAILED -> error?.let { NoticeView(it.toNotice(), Modifier.padding(16.dp), fixes = fixes) }
        LogBody.READING -> LogSkeleton(reading ?: stringResource(R.string.logs_reading))
        // A live log with no line yet says so in its last row ("Live · no lines yet"), not in a sentence over it; where the newest line would be.
        LogBody.EMPTY -> Box(Modifier.fillMaxSize(), contentAlignment = newestEdge) { if (tail != null) tail() else EmptyNote(empty ?: stringResource(R.string.logs_empty), Modifier.padding(16.dp)) }
        // Lines are there, and the filters hide every one: said over the last row, or a live log would read as quiet.
        LogBody.HIDDEN ->
          Box(Modifier.fillMaxSize(), contentAlignment = filterEdge) {
            Column {
              EmptyNote(stringResource(if (remember(filter) { Match(filter).unread }) R.string.logs_none_match_plain else R.string.logs_none_match), Modifier.padding(16.dp), action = stringResource(R.string.clear_filters)) {
                filterBy("", false)
              }
              older?.failed?.let { OlderFailed(it, fixes, older.retry, Modifier.padding(horizontal = 16.dp)) }
              tail?.invoke()
            }
          }
        LogBody.LINES ->
          // One selection for the log: it runs across lines.
          Box(Modifier.fillMaxSize()) {
          // A selection copies the lines without the places drawn in them for a long token to break.
          CopiesWithoutBreaks {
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
              itemsIndexed(newestFirst, key = { i, _ -> keys[keys.lastIndex - i] }) { i, line -> LogRow(line, looks[looks.lastIndex - i], frame, sources, arrived, noWrap, colors, opened, onRestart?.takeIf { line.seq in newestRestarts }, today, keepTop, holes[line.seq], fill, around, picked == line.seq, aside?.seq == line.seq) { picked = if (it) line.seq else null } }
              // Laid out from the bottom, so this comes above the oldest line.
              if (older != null) {
                item(key = "older") {
                  // A polite live region: a screen reader hears that older lines are read, then that none are older.
                  Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    // Older lines come in at this edge: the spinner is where they will show.
                    if (older.loading) Reading(stringResource(R.string.logs_older_reading))
                    older.note?.let { NotSelectable { EmptyNote(it) } }
                    older.failed?.let { NotSelectable { OlderFailed(it, fixes, older.retry) } }
                  }
                }
              }
            }
          }
          }
          // Lines that show their second keep the minute of the top one pinned over them (with its day when it is not today), lines that show their full time its day when it is not today; with the top line's source while that line does not show its name.
          if (frame.timeChars > 0)
            PinnedRule(list, remember(keys, shown, looks) { keys.indices.associate { keys[it] to (shown[it] to looks[it]) } }, sources, frame, today) { line ->
              if (frame.full) pinnedDay(line, zone, today)?.let { dayOf(it, today).text() } else pinnedMinute(line, zone, today)?.text()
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

/** The line of [view] in the middle of the screen, and how far its foot is from the newest edge; null when none shows. */
private fun middleLine(list: LazyListState, view: LogView): Pair<Long, Int>? {
  val info = list.layoutInfo
  val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
  val item = info.visibleItemsInfo.filter { it.key in view.rows }.minByOrNull { abs(it.offset + it.size / 2 - middle) } ?: return null
  return view.shown[view.rows.getValue(item.key)].seq to item.offset
}

/** From this width, wider than a phone's, the errors chip says what it counts. */
private val LONG_ERRORS_FROM = 600.dp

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

/** The longest clock of [lines], in characters: a line's day is told by a rule over it, not in the column. */
internal fun timeChars(lines: List<LogLine>): Int = lines.maxOfOrNull { it.time?.let(::clockPart)?.length ?: 0 } ?: 0

/** The width of one character of the lines' Mono type at this font scale. */
@Composable
private fun monoAdvance(): Float {
  val measurer = rememberTextMeasurer()
  val style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)
  val density = LocalDensity.current
  return remember(style, density) { measurer.measure("0".repeat(ADVANCE_SAMPLE), style, softWrap = false).size.width.toFloat() / ADVANCE_SAMPLE }
}

/** How many characters are measured for [monoAdvance], so rounding to a pixel is spread over them. */
private const val ADVANCE_SAMPLE = 100

/**
 * How the lines are laid out when they do not wrap: each message on one row, moved by [reach],
 * in a column [widthPx] wide, [charPx] a character, so a line can tell whether it runs past it;
 * the time and level stay in place while [pinned], else they move with the message. The level
 * takes its column on every line of a structured log ([levelApart]).
 */
internal class NoWrap(val reach: LineReach, val widthPx: Float, val charPx: Float, val pinned: Boolean, val levelApart: Boolean)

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

/**
 * [text] with the [runs] its codes styled, in the theme's ANSI colors ([palette]): a color, the
 * faint text for dim, the semibold cut for bold, italic, underline, and the faint wash of a
 * background where [washes] (not on an error line, whose wash already says the most).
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
