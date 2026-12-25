package casa.nerds.lookout.ui.logs

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import android.content.ClipData
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.NotSelectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.drawFailGlyph
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.text.dayOf
import casa.nerds.lookout.ui.components.text
import java.time.LocalDate
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/**
 * The room of a log's lines at this width and font: [charPx] a Mono character, [rowChars]
 * characters a row. With [full], every line shows its clock (`08:14:03`) under a rule of its day
 * where the day changes; else its second (`:03`) under a rule of its minute. [timeChars] is the
 * time column, 0 when no line has a time.
 */
internal class LineFrame(val charPx: Float, val rowChars: Int, val full: Boolean, val timeChars: Int) {
  /** The characters before a message: the time and a space. */
  val prefixChars: Int = if (timeChars == 0) 0 else timeChars + 1

  /** The time column of [line] as it shows, its width whatever the line. */
  fun time(line: LogLine): String =
    when {
      timeChars == 0 -> ""
      line.time == null -> " ".repeat(timeChars)
      full -> clockPart(line.time).padEnd(timeChars)
      else -> ":" + line.time.takeLast(2)
    }
}

/** The time column's characters: the longest clock, [longest], with the full time, else a second. */
internal fun timeColumnChars(full: Boolean, longest: Int): Int = if (longest == 0) 0 else if (full) longest else SECOND_CHARS

/** `:03`: a line's second, which its minute rule completes. */
private const val SECOND_CHARS = 3

/** The room a line takes above and under its text: none between the wrapped rows of a line, so 4 dp between two lines. */
private val LINE_PAD = 2.dp

/** The more a new run of a source takes above its first line, with a gap in the bar. */
private val RUN_GAP = 4.dp

/** The bar of a line's source: its width, and where it starts in the 16 dp gutter. */
private val BAR_WIDTH = 4.dp
private val BAR_X = 4.dp

/** The fail glyph that marks an error line on its bar. */
private val GLYPH = 12.dp

/** A dashed bar, a sidecar's: its dashes and the room between them. */
private val DASH = 6.dp
private val DASH_GAP = 4.dp

/**
 * One row of the log: a marker, or a line, under the rule of its minute when it is the first of
 * it and lines show their second (with its day when it is the first of that day, [minuteRule]),
 * or of its day when it is the first of it and lines show their full time ([dayRuled], against
 * [today]). [opened] holds what the reader unfolded or folded, by
 * line, so it stays as lines come and rows scroll out of view. While filters hide lines, [onAround]
 * shows the ones around this one: a line [picked] by a tap ([onPick]) offers it. [marked] is the
 * line the reader came from that way.
 */
@Composable
internal fun LogRow(
  line: LogLine,
  look: LineLook,
  frame: LineFrame,
  sources: LogSources?,
  arrived: State<Arrival?>,
  noWrap: NoWrap?,
  colors: Boolean,
  opened: SnapshotStateMap<Long, Boolean>,
  onRestart: ((String?, String?) -> Unit)?,
  today: LocalDate,
  keepTop: (Int) -> Unit = {},
  hole: HoleLook? = null,
  onFill: ((LogLine) -> Unit)? = null,
  onAround: ((LogLine) -> Unit)? = null,
  picked: Boolean = false,
  marked: Boolean = false,
  onPick: (Boolean) -> Unit = {},
) {
  val rule = ruled(frame, look, line)
  val dayRule = dayRuled(frame, look, today)
  val named = namesItsSource(frame, look, line, today)
  Column(Modifier.fillMaxWidth()) {
    if (rule) line.time?.let { MinuteRule(minuteRule(look, it, today).text(), null, null) }
    if (dayRule) look.day?.let { MinuteRule(dayOf(it, today).text(), null, null) }
    val marker = line.marker
    if (marker != null) MarkerLine(line, marker, sources, frame, onRestart, hole, onFill) else Line(line, look, frame, sources, arrived, noWrap, colors, opened, named, keepTop, onAround, picked, marked, onPick)
  }
}

/** A rule that names the minute or the day of the lines under it, and, pinned over them, the source of a top line that does not show it. */
@Composable
internal fun MinuteRule(minute: String, label: String?, color: Color?, modifier: Modifier = Modifier) {
  NotSelectable {
    Row(modifier.fillMaxWidth().padding(start = ROW_START, end = ROW_START, top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(minute, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, maxLines = 1, softWrap = false)
      if (label != null && color != null) Text(label, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, softWrap = false)
      HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
  }
}

/**
 * The rule of the top line's minute or day, [name] (none when null), pinned over the lines while
 * older ones are above them, with the top line's source while that line does not show it
 * ([pinnedSource]): when and who wrote the top line stay on screen. [byKey] finds the line of a
 * row of the list and its look by its key, which stays right while a batch of lines and the
 * layout are out of step.
 */
@Composable
internal fun PinnedRule(list: LazyListState, byKey: Map<Any, Pair<LogLine, LineLook>>, sources: LogSources?, frame: LineFrame, today: LocalDate, name: @Composable (LogLine) -> String?) {
  val under = pinnedRuleHeight()
  val top by
    remember(list, byKey) {
      derivedStateOf {
        if (!list.canScrollForward) return@derivedStateOf null
        val info = list.layoutInfo
        val hit = topRow(info.visibleItemsInfo, (info.viewportEndOffset - under).toInt()) ?: return@derivedStateOf null
        byKey[hit.key]?.takeIf { it.first.time != null }
      }
    }
  val (line, look) = top ?: return
  val named = name(line) ?: return
  val label = pinnedSource(frame, look, line, today, sources?.label?.invoke(line))
  val color = if (label != null) sources?.color?.invoke(line) else null
  Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
    MinuteRule(named, label, color, Modifier.padding(bottom = 4.dp))
    // Where the lines are cut under it, so a row sliced there reads as cut on purpose.
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
  }
}

/** The room of the pinned rule besides its text: 8 dp over it, 4 dp under it. */
private val PINNED_ROOM = 12.dp

/** The height of the pinned rule, in pixels: the line whose foot is under it is the one it names, not one it hides. */
@Composable
internal fun pinnedRuleHeight(): Float = with(LocalDensity.current) { (PINNED_ROOM + 1.dp).toPx() + MaterialTheme.typography.labelSmall.lineHeight.toPx() }

/**
 * A line of the log. The bar of its source runs down the gutter, broken before a new run; the
 * name of the source starts a run, on the first row while it leaves the message room, else on a
 * row of its own over the message. An error line is marked by the fail glyph on the bar and a
 * faint wash, and the bar is red down the lines its source wrote with it. Wrapped rows line up
 * under the message, so the time column keeps a clean edge; a line longer than [FOLD_ROWS] rows
 * folds to them, a tap or its chevron opening it. Unwrapped ([noWrap]), the message slides
 * sideways with the others while the time and the level stay, and a tap shows the line whole.
 * With [onAround], a tap picks the line too, whatever its length, and a tap on a [picked] one lets
 * it go.
 */
@Composable
private fun Line(
  line: LogLine,
  look: LineLook,
  frame: LineFrame,
  sources: LogSources?,
  arrived: State<Arrival?>,
  noWrap: NoWrap?,
  colors: Boolean,
  opened: SnapshotStateMap<Long, Boolean>,
  runStart: Boolean,
  keepTop: (Int) -> Unit,
  onAround: ((LogLine) -> Unit)?,
  picked: Boolean,
  marked: Boolean,
  onPick: (Boolean) -> Unit,
) {
  val palette = LookoutTheme.colors
  val label = sources?.label?.invoke(line)
  val source = if (label != null) sources.color(line) else null
  val sidecar = label != null && sources.sidecar(line)
  val inline = runStart && label != null && nameInline(frame.rowChars, frame.prefixChars, label.length)
  val nameRow = runStart && label != null && !inline
  val user = opened[line.seq]
  // Laid out folded first: the layout tells whether the line is longer than its fold, and where its rows end.
  var longer by remember(line.seq) { mutableStateOf(false) }
  // Checked again at each change of the filter's matches: a line laid out whole is not checked.
  var matchPast by remember(line.seq, look.matches) { mutableStateOf(false) }
  val foldable = noWrap == null && longer && !look.block
  val open = if (foldable) !folds(user, longer = true, whole = false, matchPastFold = matchPast) else user == true
  val sliding = noWrap?.takeIf { !open }
  val whole = sliding == null
  val capped = whole && folds(user, longer = true, whole = look.block, matchPastFold = matchPast)
  val taps = foldable || line.fields.isNotEmpty() || noWrap != null && (open || runsPast(line, noWrap.charPx, noWrap.widthPx, levelApart = noWrap.levelApart))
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
  val wash = palette.logErrorWash
  val fail = palette.glyphFail
  val mark = palette.glyphMark
  val ink = if (look.closing) palette.healthFail else if (sidecar) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
  val shownText = remember(line, look) { look.shown(line.text) }
  val message = remember(line, look, palette, colors, whole) { message(line, look, palette, colors, breaks = whole) }
  val level = line.level?.let { it.uppercase().take(LEVEL_CHARS).padEnd(LEVEL_CHARS) + " " }
  val levelStyle = line.level?.let { toneOf(it) }?.let { levelStyle(it) }
  val name = if (inline) label + " ".repeat(NAME_GAP) else ""
  val style = MaterialTheme.typography.bodySmall
  val density = LocalDensity.current
  val prefixDp = with(density) { (frame.prefixChars * frame.charPx).toDp() }
  val lineDp = with(density) { style.lineHeight.toDp() }
  val gap = if (runStart) RUN_GAP else 0.dp
  val described = listOfNotNull(line.time, listOfNotNull(line.source, line.container).joinToString("/").takeIf { label != null }, line.level?.uppercase(), shownText).joinToString(", ")
  val actionLabel = stringResource(if (open) R.string.logs_line_fold else R.string.logs_line_whole)
  val aroundLabel = stringResource(R.string.logs_around)
  // A line opened or folded by the reader keeps its top where it was: the list is laid out from the bottom, so its height change is given back.
  var toggled by remember { mutableStateOf(false) }
  var tapped by remember { mutableIntStateOf(0) }
  var height by remember { mutableIntStateOf(0) }
  // A tap that changes no height (fields that fit already) leaves nothing for a later change of size to act on.
  LaunchedEffect(tapped) {
    withFrameNanos {}
    withFrameNanos {}
    toggled = false
  }
  val toggle = {
    toggled = true
    tapped++
    // Picked, a line is open: one that is open already stays so, and a tap that lets it go folds it.
    if (onAround == null || taps && open == picked) opened[line.seq] = !open
    if (onAround != null) onPick(!picked)
  }
  val cut = MaterialTheme.colorScheme.outlineVariant
  Column(
    Modifier.fillMaxWidth()
      .drawBehind {
        val from = gap.toPx()
        if (marked) drawRect(tint, topLeft = Offset(0f, from), size = Size(size.width, size.height - from))
        else if (look.error) drawRect(wash, topLeft = Offset(0f, from), size = Size(size.width, size.height - from))
        if (fade.value > 0f) drawRect(tint, alpha = fade.value)
        // The glyph sits on the message's first row, the bar broken around it.
        val glyphY = from + LINE_PAD.toPx() + (if (nameRow) lineDp.toPx() else 0f) + lineDp.toPx() / 2
        val lane = if (look.block) fail else source
        if (lane != null) {
          val dashed = sidecar && !look.block
          if (look.error) {
            bar(lane, from, glyphY - GLYPH.toPx() / 2 - 2.dp.toPx(), dashed)
            bar(lane, glyphY + GLYPH.toPx() / 2 + 2.dp.toPx(), size.height, dashed)
          } else bar(lane, from, size.height, dashed)
        }
        if (look.error) drawFailGlyph(fail, mark, Offset(BAR_X.toPx() + BAR_WIDTH.toPx() / 2, glyphY), GLYPH.toPx())
      }
      .onSizeChanged {
        if (toggled) keepTop(it.height - height)
        toggled = false
        height = it.height
      }
      // Only a line with more to show takes a tap: a plain line is not read out as a disabled button.
      .then(if (taps || onAround != null) Modifier.clickable(onClickLabel = actionLabel) { toggle() } else Modifier)
      // Read whole: the full time and source a row shows only in part.
      .clearAndSetSemantics {
        contentDescription = described
        if (taps) onClick(actionLabel) { toggle(); true }
        if (onAround != null) customActions = listOf(CustomAccessibilityAction(aroundLabel) { onAround(line); true })
      }
      // Unwrapped, a message runs to the edge of the log, where it is cut.
      .padding(start = ROW_START, end = if (whole) ROW_START else 0.dp, top = gap + LINE_PAD, bottom = LINE_PAD),
  ) {
    if (nameRow) Text(label, fontFamily = Mono, style = style, color = source!!, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = prefixDp))
    if (sliding == null) {
      val text =
        remember(message, frame.full, frame.timeChars, name, label, source, level, palette) {
          buildAnnotatedString {
            withStyle(SpanStyle(color = palette.textTertiary)) { append(frame.time(line)) }
            if (frame.prefixChars > 0) append(" ")
            if (name.isNotEmpty() && source != null) {
              withStyle(SpanStyle(color = source)) { append(label!!) }
              append(" ".repeat(NAME_GAP))
            }
            if (level != null) withStyle(levelStyle?.invoke(palette) ?: SpanStyle()) { append(level) }
            append(message)
          }
        }
      // Where the filter matches in the text drawn, past what comes before the message and the break places.
      val marks = remember(text, message, look.matches) { look.matches.map { LineBreaks.range(message.text, it).let { r -> (r.first + text.length - message.length)..(r.last + text.length - message.length) } } }
      // Wrapped rows keep the message's own indent (a frame of a traceback), up to half the row.
      val ownIndent = remember(shownText) { shownText.takeWhile { it == ' ' }.length }.coerceAtMost(frame.rowChars / 2)
      val indent = with(density) { ((frame.prefixChars + ownIndent) * frame.charPx).toSp() }
      var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
      Box(Modifier.fillMaxWidth()) {
        Text(
          text,
          color = ink,
          style = style.copy(fontFamily = Mono, textIndent = TextIndent(restLine = indent)),
          maxLines = if (capped) FOLD_ROWS else Int.MAX_VALUE,
          modifier = Modifier.filterMarks(marks) { laid },
          onTextLayout = { layout: TextLayoutResult ->
            laid = layout
            if (capped) {
              longer = layout.hasVisualOverflow
              // A match that runs past the fold, all of it or its end, opens the line.
              if (marks.isNotEmpty() && layout.lineCount >= FOLD_ROWS && marks.any { it.last >= layout.getLineEnd(FOLD_ROWS - 1, visibleEnd = true) }) matchPast = true
            } else longer = layout.lineCount > FOLD_ROWS
          },
        )
        // In the gutter at the end of its last row shown: the line takes the tap, the chevron says it unfolds.
        if (foldable) FoldChevron(open, Modifier.align(Alignment.BottomEnd).offset(x = ROW_START + CHEVRON_OUT, y = (CHEVRON - lineDp) / 2), describe = false)
      }
      if (line.fields.isNotEmpty()) Fields(line, open, whole = true, Modifier.padding(start = prefixDp))
    } else {
      SlidingLine(line, look, frame, sliding, label.takeIf { inline }, source, level, levelStyle, message, ink, cut)
      if (line.fields.isNotEmpty()) Fields(line, open = false, whole = false, Modifier.padding(start = prefixDp))
    }
    // The label starts under the message, the button's own padding before it.
    if (onAround != null && picked) NotSelectable { TextButton({ onAround(line) }, Modifier.padding(start = prefixDp).offset(x = -BUTTON_PAD)) { Text(aroundLabel) } }
  }
}

/** The room a text button keeps before its label. */
private val BUTTON_PAD = 12.dp

/**
 * Marks [ranges] of a text behind it, the matches of the log's filter, as the find of a YAML
 * marks its occurrences ([casa.nerds.lookout.ui.objects.yamlFindMarks]): drawn, not styled into
 * the text, so the lines are not laid out again as the filter is typed.
 */
@Composable
private fun Modifier.filterMarks(ranges: List<IntRange>, layout: () -> TextLayoutResult?): Modifier {
  if (ranges.isEmpty()) return this
  val mark = MaterialTheme.colorScheme.primaryContainer
  return drawBehind {
    val l = layout() ?: return@drawBehind
    // What a folded line shows: the rest is laid out past its last row and not drawn.
    val end = l.getLineEnd(l.lineCount - 1, visibleEnd = true)
    for (r in ranges) {
      if (r.first >= end) break
      drawPath(l.getPathForRange(r.first, minOf(r.last + 1, end)), mark)
    }
  }
}

/** The size of the fold chevron, as [FoldChevron] draws it. */
private val CHEVRON = 20.dp

/** How far the chevron's box runs past the log's edge, so the arrow it draws, inset in its box, sits in the end gutter clear of the text. */
private val CHEVRON_OUT = 4.dp

/** The fields of a structured line, two rows of them until it is opened, one unwrapped. */
@Composable
private fun Fields(line: LogLine, open: Boolean, whole: Boolean, modifier: Modifier) {
  Text(
    line.fieldText,
    fontFamily = Mono,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = if (open) Int.MAX_VALUE else if (whole) 2 else 1,
    softWrap = whole,
    overflow = if (whole) TextOverflow.Ellipsis else TextOverflow.Clip,
    modifier = modifier,
  )
}

/**
 * An unwrapped line: its message on one row, moved with the others by [noWrap]'s reach and cut by
 * a hairline once scrolled; the time and the level stay while it [NoWrap.pinned], else they move
 * with it, as in a terminal.
 */
@Composable
private fun SlidingLine(line: LogLine, look: LineLook, frame: LineFrame, noWrap: NoWrap, name: String?, source: Color?, level: String?, levelStyle: ((casa.nerds.lookout.ui.theme.LookoutColors) -> SpanStyle)?, message: AnnotatedString, ink: Color, cut: Color) {
  val palette = LookoutTheme.colors
  val style = MaterialTheme.typography.bodySmall
  val density = LocalDensity.current
  val prefixDp = with(density) { (frame.prefixChars * frame.charPx).toDp() }
  val levelDp = with(density) { ((LEVEL_CHARS + 1) * frame.charPx).toDp() }
  val time = @Composable { if (frame.prefixChars > 0) Text(frame.time(line), fontFamily = Mono, style = style, color = palette.textTertiary, maxLines = 1, softWrap = false, modifier = Modifier.width(prefixDp)) }
  val levelText = @Composable { if (level != null) Text(AnnotatedString(level, levelStyle?.invoke(palette) ?: SpanStyle()), fontFamily = Mono, style = style, color = ink, maxLines = 1, softWrap = false, modifier = Modifier.width(levelDp)) }
  val body =
    remember(message, name, source) {
      buildAnnotatedString {
        if (name != null && source != null) {
          withStyle(SpanStyle(color = source)) { append(name) }
          append(" ".repeat(NAME_GAP))
        }
        append(message)
      }
    }
  val marks = remember(body, message, look.matches) { look.matches.map { (it.first + body.length - message.length)..(it.last + body.length - message.length) } }
  var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
  val marked = Modifier.filterMarks(marks) { laid }
  val moves = { m: Modifier ->
    // Drawn past the row's padding, so the hairlines of the rows join into one line.
    m.drawWithContent {
      drawContent()
      if (noWrap.reach.offset > 0f) drawRect(cut, topLeft = Offset(0f, -LINE_PAD.toPx()), size = Size(1.dp.toPx(), size.height + 2 * LINE_PAD.toPx()))
    }.clipToBounds().slides(noWrap.reach, end = ROW_START)
  }
  // What moves is laid out left to right, as the lines read, so it opens on their start in any locale.
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Row(Modifier.fillMaxWidth()) {
      if (noWrap.pinned) {
        time()
        levelText()
        Text(body, color = ink, style = style.copy(fontFamily = Mono), maxLines = 1, softWrap = false, onTextLayout = { laid = it }, modifier = moves(Modifier.weight(1f)).then(marked))
      } else {
        Row(moves(Modifier.weight(1f))) {
          time()
          levelText()
          Text(body, color = ink, style = style.copy(fontFamily = Mono), maxLines = 1, softWrap = false, onTextLayout = { laid = it }, modifier = marked)
        }
      }
    }
  }
}

/**
 * What shows of [line]'s text, styled: its escape codes' colors when [colors] (no background on
 * an error line, whose wash already says the most), its level word by its tone, and the places
 * where a long token may break when it wraps ([breaks]).
 */
private fun message(line: LogLine, look: LineLook, palette: casa.nerds.lookout.ui.theme.LookoutColors, colors: Boolean, breaks: Boolean): AnnotatedString {
  val styled = if (colors && line.styles.isNotEmpty()) styledText(line.text, line.styles, palette, washes = !look.error) else AnnotatedString(line.text)
  val kept = if (look.from == 0) styled else styled.subSequence(look.from, styled.length)
  val shown = if (look.lead.isEmpty()) kept else AnnotatedString(look.lead) + kept
  val leveled =
    if (look.level == null || look.tone == null) shown
    else buildAnnotatedString {
      append(shown)
      addStyle(levelStyle(look.tone)(palette), look.level.first, look.level.last + 1)
    }
  return if (breaks) LineBreaks.insert(leveled) else leveled
}

/** How a level word of [tone] is set: debug and info in the faint gray, a warning amber, an error red in the semibold cut. */
private fun levelStyle(tone: LevelTone): (casa.nerds.lookout.ui.theme.LookoutColors) -> SpanStyle = { p ->
  when (tone) {
    LevelTone.QUIET -> SpanStyle(color = p.textTertiary)
    LevelTone.WARN -> SpanStyle(color = p.healthWarn)
    LevelTone.ERROR -> SpanStyle(color = p.healthFail, fontWeight = FontWeight.SemiBold)
  }
}

/** The bar of a source down the gutter from [from] to [to], solid or dashed. */
private fun DrawScope.bar(color: Color, from: Float, to: Float, dashed: Boolean) {
  if (to <= from) return
  if (!dashed) return drawRect(color, topLeft = Offset(BAR_X.toPx(), from), size = Size(BAR_WIDTH.toPx(), to - from))
  var y = from
  while (y < to) {
    drawRect(color, topLeft = Offset(BAR_X.toPx(), y), size = Size(BAR_WIDTH.toPx(), minOf(DASH.toPx(), to - y)))
    y += (DASH + DASH_GAP).toPx()
  }
}

/**
 * A marker among the lines: a pod that joined, left (and why) or whose container restarted, a
 * replay shown whole or lines left out, at its time in the time column, in the pod's color, quieter than a line.
 * Read whole by a screen reader, which hears the pod's whole name and its container's. The
 * marker of a restart opens the run before it on a tap ([onRestart]), which its end says in the
 * accent. The marker of skipped lines says how they stand ([hole]) and asks for them on a tap ([onFill]).
 */
@Composable
private fun MarkerLine(line: LogLine, marker: LogMarker, sources: LogSources?, frame: LineFrame, onRestart: ((String?, String?) -> Unit)?, hole: HoleLook?, onFill: ((LogLine) -> Unit)?) {
  val pod = listOfNotNull(line.source, line.container).joinToString("/")
  val name = sources?.label?.invoke(line) ?: line.container ?: pod
  val text =
    when (marker) {
      LogMarker.Joined -> stringResource(R.string.logs_marker_joined, name)
      is LogMarker.Left -> stringResource(R.string.logs_marker_left, name, leftWhy(marker.end))
      is LogMarker.Restarted -> stringResource(R.string.logs_marker_restarted, name, marker.attempt)
      LogMarker.Replayed -> stringResource(R.string.logs_marker_replayed)
      LogMarker.Skipped ->
        when (hole) {
          HoleLook.Gone -> stringResource(R.string.logs_marker_skipped_gone, name)
          is HoleLook.Stored -> stringResource(R.string.logs_marker_skipped_gone, name)
          is HoleLook.Unstored -> stringResource(R.string.logs_marker_skipped_unstored, name, hole.store)
          HoleLook.Full -> stringResource(R.string.logs_marker_skipped_full, name)
          is HoleLook.Failed -> stringResource(R.string.logs_marker_skipped_failed, name, hole.failure.toNotice(Scope.SECTION).title.text())
          HoleLook.Open, HoleLook.Reading, null -> stringResource(R.string.logs_marker_skipped, name)
        }
      is LogMarker.FromStore -> pluralStringResource(R.plurals.logs_marker_from_store, marker.count, name, marker.count, marker.store)
      is LogMarker.StoreEnds -> stringResource(R.string.logs_marker_store_ends, name, marker.store)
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
      LogMarker.Skipped ->
        when (hole) {
          HoleLook.Gone -> stringResource(R.string.logs_marker_skipped_gone_described, pod, line.time.orEmpty())
          is HoleLook.Stored -> stringResource(R.string.logs_marker_skipped_gone_described, pod, line.time.orEmpty())
          is HoleLook.Unstored -> stringResource(R.string.logs_marker_skipped_unstored_described, pod, line.time.orEmpty(), hole.store)
          HoleLook.Full -> stringResource(R.string.logs_marker_skipped_full_described, pod, line.time.orEmpty())
          HoleLook.Reading -> stringResource(R.string.logs_marker_skipped_reading_described, pod, line.time.orEmpty())
          is HoleLook.Failed -> stringResource(R.string.logs_marker_skipped_failed_described, pod, line.time.orEmpty(), hole.failure.told().text())
          HoleLook.Open, null -> stringResource(R.string.logs_marker_skipped_described, pod, line.time.orEmpty())
        }
      is LogMarker.FromStore -> pluralStringResource(R.plurals.logs_marker_from_store_described, marker.count, pod, marker.count, marker.store, line.time.orEmpty())
      is LogMarker.StoreEnds -> stringResource(R.string.logs_marker_store_ends_described, marker.store, pod, line.time.orEmpty())
    }
  val fills = onFill.takeIf { hole == HoleLook.Open || hole is HoleLook.Failed || hole is HoleLook.Stored }
  val onTap: (() -> Unit)? =
    if (marker is LogMarker.Restarted) onRestart?.let { open -> { open(line.source, line.container) } } else fills?.let { fill -> { fill(line) } }
  val tapDescribed =
    when {
      marker is LogMarker.Restarted -> stringResource(R.string.logs_marker_open_previous_described)
      hole is HoleLook.Stored -> stringResource(R.string.logs_marker_show_stored_described, hole.store)
      else -> stringResource(R.string.logs_marker_show_skipped_described)
    }
  // What the marker's end says: what a tap does, or that it is being done.
  val end =
    when {
      onTap != null && marker is LogMarker.Restarted -> stringResource(R.string.logs_marker_open_previous)
      onTap != null && hole is HoleLook.Stored -> stringResource(R.string.logs_marker_show_stored, hole.store)
      onTap != null -> stringResource(if (hole is HoleLook.Failed) R.string.read_retry else R.string.logs_marker_show_skipped)
      hole == HoleLook.Reading -> stringResource(R.string.logs_marker_reading_skipped)
      else -> null
    }
  val prefixDp = with(LocalDensity.current) { (frame.prefixChars * frame.charPx).toDp() }
  NotSelectable {
    Row(
      Modifier.fillMaxWidth()
        .then(if (onTap != null) Modifier.clickable(onClickLabel = tapDescribed, onClick = onTap) else Modifier)
        // Being read, the row keeps its height.
        .then(if (end != null) Modifier.heightIn(min = 48.dp) else Modifier)
        // The tap keeps its action and label: only the text is replaced by the whole sentence.
        .clearAndSetSemantics {
          contentDescription = described
          if (hole == HoleLook.Reading || hole is HoleLook.Failed) liveRegion = LiveRegionMode.Polite
        }
        .padding(start = ROW_START, end = ROW_START, top = RUN_GAP + LINE_PAD, bottom = LINE_PAD),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      // In the time column, so the sentence starts where the messages do.
      if (frame.prefixChars > 0) Text(frame.time(line), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary, maxLines = 1, softWrap = false, modifier = Modifier.width(prefixDp))
      Text(text, style = MaterialTheme.typography.labelSmall, color = sources?.color?.invoke(line) ?: MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
      if (end != null) Text(end, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall, color = if (onTap != null) MaterialTheme.colorScheme.primary else LookoutTheme.colors.textTertiary, maxLines = 1, softWrap = false)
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
 * The lines' selection copies them without the break places drawn in them ([LineBreaks]), as
 * [content] copies anything else.
 */
@Composable
internal fun CopiesWithoutBreaks(content: @Composable () -> Unit) {
  val clipboard = LocalClipboard.current
  val stripping =
    remember(clipboard) {
      object : Clipboard by clipboard {
        override suspend fun setClipEntry(clipEntry: ClipEntry?) = clipboard.setClipEntry(clipEntry?.let(::withoutBreaks))
      }
    }
  CompositionLocalProvider(LocalClipboard provides stripping, content = content)
}

/** [entry] with the break places taken out of its text, its label and flags kept. */
private fun withoutBreaks(entry: ClipEntry): ClipEntry {
  val clip = entry.clipData
  if (clip.itemCount == 0) return entry
  val text = clip.getItemAt(0).text?.toString() ?: return entry
  val stripped = LineBreaks.strip(text)
  if (stripped == text) return entry
  return ClipEntry(ClipData(clip.description, ClipData.Item(stripped)))
}
