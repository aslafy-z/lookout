package casa.nerds.lookout.ui.objects

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.YamlFold
import casa.nerds.lookout.kube.YamlLine
import casa.nerds.lookout.kube.YamlLines
import casa.nerds.lookout.kube.YamlPath
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.NotSelectable
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.highlightedYaml
import casa.nerds.lookout.ui.theme.Mono

/**
 * The YAML of an object, whole, to read: one row of the page holds the field that finds text in
 * it and, while nothing is typed there, its copy; under it the text, line by line.
 *
 * Each line has its number in a gutter, as in the YAML editor. A line longer than the screen
 * wraps, and what wraps hangs one level under where the line starts, next to a rule: the indent
 * that carries the structure stays readable, and a sideways drag stays the gesture of the tabs.
 * What the API server set on the object is in the secondary text color, and the manifest
 * `kubectl apply` keeps in an annotation is folded under its key until its row is tapped
 * ([YamlLines]). A selection runs across the lines and copies them as they are written.
 *
 * The indent of a line never takes a row alone: a value longer than the rest of the row, such as
 * a manifest `kubectl apply` keeps on one line, breaks within itself next to its line number.
 * Its spaces are unbreakable on screen and spaces again in a copy.
 *
 * The occurrences of the search are marked, and the one in hand is brought into view when it is
 * not on screen. What is folded is not searched: it repeats the object, and every search would
 * land in it first. A [masked] form is shown until a person asks for the YAML.
 *
 * With [onExplain], a tap on a line opens what the schema of the kind says of its field
 * ([FieldSheet]), and from there the page that explains the kind at that field.
 */
@Composable
internal fun YamlTab(yaml: String, masked: String? = null, onExplain: ((ExplainKey) -> Unit)? = null) {
  var shown by rememberSaveable { mutableStateOf(masked == null) }
  var unfolded by rememberSaveable { mutableStateOf(false) }
  val text = if (shown || masked == null) yaml else masked
  val lines = remember(text) { YamlLines.of(text) }
  val folded = remember(lines, unfolded) { if (unfolded) emptyList() else lines.folds.map { it.keyEnd..lines.lines[it.last].end } }
  val find = rememberYamlFind(text, folded)
  val colored = highlightedYaml(text)
  // A line that holds more than a comment opens what the schema says of its field, when the text names its kind.
  val named = remember(text) { describedKind(text) }
  val describes = onExplain != null && named != null
  // The keys of the line asked about: a read of the object that changes its text leaves the sheet open.
  var describing by remember { mutableStateOf<List<String>?>(null) }
  describing?.let { keys ->
    // The kind's page opens in place of the sheet.
    val open: ((ExplainKey) -> Unit)? =
      onExplain?.let { explain ->
        { key ->
          describing = null
          explain(key)
        }
      }
    FieldSheet(keys, named, onDismiss = { describing = null }, onExplain = open)
  }
  val rows = remember(lines, unfolded) { lines.shown(if (unfolded) lines.folds.map { it.first }.toSet() else emptySet()) }
  val list = rememberLazyListState()
  val layouts = remember(text) { HashMap<Int, TextLayoutResult>() }
  SideEffect {
    find.onScreen = {
      val items = list.layoutInfo.visibleItemsInfo
      val first = items.firstOrNull()?.let { rows.getOrNull(it.index) }
      val last = items.lastOrNull()?.let { rows.getOrNull(it.index) }
      if (first == null || last == null) null else lines.lines[first].start..lines.lines[last].end
    }
  }
  LaunchedEffect(find.jump) {
    val at = find.found.starts.getOrNull(find.current) ?: return@LaunchedEffect
    val line = lines.at(at)
    val inLine = at - lines.lines[line].start
    list.bringIntoView(rows.indexOf(line)) { layouts[line]?.takeIf { inLine < it.layoutInput.text.length }?.getBoundingBox(inLine)?.let { it.top..it.bottom } }
  }

  val style = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono)
  val measurer = rememberTextMeasurer()
  val density = LocalDensity.current
  // The width of one character: every one has the same, and the gutter and the hang count in them.
  val column = remember(style, density) { measurer.measure("0".repeat(COLUMNS), style).size.width.toFloat() / COLUMNS }
  val gutter = with(density) { (column * lines.lines.size.toString().length).toDp() }

  Column {
    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      YamlFindField(find, Modifier.weight(1f).padding(end = if (find.query.isEmpty()) 0.dp else 12.dp))
      // A search takes the row: its count and its steps need the width.
      if (find.query.isEmpty()) {
        if (masked != null) TextButton(onClick = { shown = !shown }, modifier = Modifier.padding(start = 4.dp)) { Text(stringResource(if (shown) R.string.object_hide else R.string.object_show)) }
        CopyButton(stringResource(R.string.object_yaml), sensitive = masked != null) { yaml }
      }
    }
    // Shown whole, it holds values the page masks: out of screenshots, and its copies flagged.
    SecureWindow(masked != null && shown)
    SensitiveCopies(masked != null) {
      SpacedCopies {
        Selectable(Modifier.weight(1f)) {
          LazyColumn(state = list, contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp), modifier = Modifier.fillMaxSize()) {
            items(rows.size, key = { rows[it] }) { i ->
              val index = rows[i]
              val line = lines.lines[index]
              val fold = lines.fold(index)?.takeIf { it.first == index }
              val said = remember(colored, line, fold, unfolded) { (if (fold != null && !unfolded) AnnotatedString(text.substring(line.start, fold.keyEnd)) else clippedLine(colored, line.start, line.end)).leadUnbroken(line.lead) }
              val describe = if (describes && said.isNotBlank() && !said.trimStart().startsWith("#")) ({ describing = YamlPath.at(text, line.start) }) else null
              YamlRow(line, said, gutter, column, style, find, fold, unfolded, { unfolded = !unfolded }, describe) { layouts[index] = it }
            }
          }
        }
      }
    }
  }
}

/**
 * One line of the YAML: its number, then its text, [said], one row as tall as its text. The key
 * of a [fold] is a row to tap, with the chevron of a value that folds; folded, it is no text to
 * select, since its value is not there. Any other line is a row to tap when it can [describe]
 * its field.
 */
@Composable
private fun YamlRow(line: YamlLine, said: AnnotatedString, gutter: Dp, column: Float, style: TextStyle, find: YamlFind, fold: YamlFold?, unfolded: Boolean, toggle: () -> Unit, describe: (() -> Unit)?, onLayout: (TextLayoutResult) -> Unit) {
  val quiet = MaterialTheme.colorScheme.onSurfaceVariant
  val rule = MaterialTheme.colorScheme.outlineVariant
  val held = remember { arrayOfNulls<TextLayoutResult>(1) }
  val hang = with(LocalDensity.current) { (column * line.hang).toSp() }
  val folded = fold != null && !unfolded
  val shown = remember(said, line.quiet, quiet) { if (line.quiet) AnnotatedString(said.text, SpanStyle(color = quiet)) else said }
  val text =
    @Composable {
      Text(
        shown,
        style = style.copy(textIndent = TextIndent(restLine = hang)),
        onTextLayout = {
          held[0] = it
          onLayout(it)
        },
        modifier =
          Modifier.fillMaxWidth()
            .drawBehind {
              // What wraps is told from a line of its own by a rule where the line starts.
              val l = held[0] ?: return@drawBehind
              if (l.lineCount < 2) return@drawBehind
              val x = column * (line.hang - 2) + RULE.toPx() / 2
              drawLine(rule, Offset(x, l.getLineTop(1)), Offset(x, l.getLineBottom(l.lineCount - 1)), RULE.toPx())
            }
            .then(if (folded) Modifier else Modifier.yamlFindMarks(find, line.start, line.end) { held[0] }),
      )
    }
  val number =
    @Composable {
      Text(line.number.toString(), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 8.dp).width(gutter).clearAndSetSemantics {})
    }
  if (fold == null) {
    val tap = describe?.let { Modifier.clickable(onClickLabel = stringResource(R.string.field_describe), onClick = it) } ?: Modifier
    Row(Modifier.fillMaxWidth().then(tap).padding(end = 16.dp)) {
      NotSelectable(number)
      text()
    }
  } else {
    val label = stringResource(if (unfolded) R.string.details_fold else R.string.details_unfold)
    val press = remember { MutableInteractionSource() }
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    // Drawn over the rows around it, so its chevron's touch square takes the taps that reach over them.
    Row(Modifier.fillMaxWidth().zIndex(1f).clickable(press, ripple(), onClickLabel = label, onClick = toggle).padding(end = 16.dp)) {
      NotSelectable(number)
      Box(Modifier.weight(1f)) { if (folded) NotSelectable(text) else text() }
      Box(
        Modifier.padding(start = 8.dp).clearAndSetSemantics {}.layout { measurable, _ ->
          val square = measurable.measure(Constraints.fixed(TOUCH.roundToPx(), TOUCH.roundToPx()))
          val width = CHEVRON.roundToPx()
          val height = lineHeight.roundToPx()
          layout(width, height) { square.place((width - square.width) / 2, (height - square.height) / 2) }
        },
      ) {
        Box(Modifier.size(TOUCH).clickable(press, null, onClick = toggle), contentAlignment = Alignment.Center) { FoldChevron(unfolded, describe = false) }
      }
    }
  }
}

/**
 * Scrolls to the item at [index] when [part] of it, its top and bottom from the top of the item,
 * is not in the upper half of the list, and brings it to the upper third, clear of the keyboard.
 * An item that was not on screen says where its part is once it is laid out.
 */
private suspend fun LazyListState.bringIntoView(index: Int, part: () -> ClosedFloatingPointRange<Float>?) {
  if (index < 0) return
  repeat(2) {
    val info = layoutInfo
    val height = info.viewportEndOffset - info.viewportStartOffset
    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
    val at = part()
    if (item != null && at != null && item.offset + at.start >= info.viewportStartOffset && item.offset + at.endInclusive <= info.viewportStartOffset + height / 2) return
    scrollToItem(index, ((at?.start ?: 0f) - height / 3f).toInt())
    if (item != null && at != null) return
    withFrameNanos {}
  }
}

/** This text with the spaces in its first [lead] characters made unbreakable, so they never end a row alone. */
private fun AnnotatedString.leadUnbroken(lead: Int): AnnotatedString {
  if (lead == 0) return this
  val chars = text.toCharArray()
  for (i in 0 until minOf(lead, chars.size)) if (chars[i] == ' ') chars[i] = NO_BREAK
  return AnnotatedString(String(chars), spanStyles, paragraphStyles)
}

/** Copies what is selected in [content] with its unbreakable spaces back to spaces, as the YAML is written. */
@Composable
private fun SpacedCopies(content: @Composable () -> Unit) {
  val clipboard = LocalClipboard.current
  val spaced =
    remember(clipboard) {
      object : Clipboard by clipboard {
        override suspend fun setClipEntry(clipEntry: ClipEntry?) = clipboard.setClipEntry(clipEntry?.let { ClipEntry(it.clipData.spaced()) })
      }
    }
  CompositionLocalProvider(LocalClipboard provides spaced, content = content)
}

private fun ClipData.spaced(): ClipData {
  val items = (0 until itemCount).map { getItemAt(it) }
  if (items.none { NO_BREAK in (it.text ?: "") }) return this
  val spaced = items.map { item -> item.text?.let { ClipData.Item(it.toString().replace(NO_BREAK, ' ')) } ?: item }
  return ClipData(description, spaced.first()).apply { spaced.drop(1).forEach { addItem(it) } }
}

private const val NO_BREAK = '\u00A0'

/** How many characters are measured to know the width of one. */
private const val COLUMNS = 100

private val RULE = 1.dp

/** The chevron of a fold, as [FoldChevron] draws it, and the square around it that takes a tap. */
private val CHEVRON = 20.dp
private val TOUCH = 48.dp

/** One line of [colored], from [start] to [end], cut after [KeyValue.SHOW_CHARS] characters: a longer one stalls its layout. */
private fun clippedLine(colored: AnnotatedString, start: Int, end: Int): AnnotatedString =
  if (end - start <= KeyValue.SHOW_CHARS) colored.subSequence(start, end) else colored.subSequence(start, start + KeyValue.SHOW_CHARS) + AnnotatedString(" …")
