package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Found
import casa.nerds.lookout.text.TextFind
import casa.nerds.lookout.ui.theme.Corners
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * A search in a YAML text: what is looked for, where it was found, and which occurrence is the
 * one in hand. What shows the YAML says which characters are on screen: a text laid out as one
 * gives its [layout] and what [visible] part of it is on screen, as the top and bottom of that
 * part in the text's own pixels; a list of lines gives [onScreen] itself.
 */
@Stable
class YamlFind {
  var query by mutableStateOf("")

  /** The occurrence in hand, as its index in [found]; -1 when there is none. */
  var current by mutableIntStateOf(-1)
    private set

  /** Moves each time the occurrence in hand is one to bring into view. */
  var jump by mutableIntStateOf(0)
    private set

  var layout by mutableStateOf<TextLayoutResult?>(null)

  /** Where a character of the text is in [layout], which may draw more than the text (the hints of a skeleton's empty values). */
  var mapping: OffsetMapping = OffsetMapping.Identity
  var visible: () -> ClosedFloatingPointRange<Float> = { 0f..0f }

  /** The first and last character on screen, from what shows the text line by line. */
  var onScreen: (() -> IntRange?)? = null

  /** The text on screen now. */
  internal var text = ""

  private var result by mutableStateOf(Result("", "", Found.NONE))

  /** The occurrences in the text on screen: none while those of an earlier text are the only ones known. */
  val found: Found get() = result.takeIf { it.text == text }?.found ?: Found.NONE

  fun next() = step { found.next(it) }

  fun previous() = step { found.previous(it) }

  /** The first and last character of what is on screen. */
  internal fun shown(): IntRange? {
    onScreen?.let { return it() }
    val l = layout ?: return null
    if (l.lineCount == 0) return null
    val part = visible()
    return mapping.transformedToOriginal(l.getLineStart(l.getLineForVerticalPosition(part.start))) until mapping.transformedToOriginal(l.getLineEnd(l.getLineForVerticalPosition(part.endInclusive)))
  }

  /**
   * Takes what was [found] of [query] in [text]. A new query starts at the first occurrence on
   * screen or after it and brings it into view; a text that changed under the same query keeps
   * the place it was at and moves nothing.
   */
  internal fun show(text: String, query: String, found: Found) {
    val asked = query != result.query
    val at = if (asked) shown()?.first ?: 0 else result.found.starts.getOrNull(current) ?: 0
    result = Result(text, query, found)
    current = found.from(at)
    if (asked && current >= 0) jump++
  }

  private fun step(to: (Int) -> Int) {
    if (found.size == 0) return
    current = to(current)
    jump++
  }

  private class Result(val text: String, val query: String, val found: Found)
}

/**
 * The search of [text], matched off the main thread once typing pauses. What starts in one of
 * [folded], parts of the text that are not shown, is not found.
 */
@Composable
fun rememberYamlFind(text: String, folded: List<IntRange> = emptyList()): YamlFind {
  val find = remember { YamlFind() }
  SideEffect { find.text = text }
  val query = find.query
  LaunchedEffect(text, query, folded) {
    if (query.isNotEmpty()) delay(FIND_AFTER_MS)
    find.show(text, query, withContext(Dispatchers.Default) { TextFind.find(text, query).without(folded) })
  }
  return find
}

/**
 * The field of a search in YAML: what to look for, then, once something is typed, the place of
 * the occurrence in hand among all ("3 of 14"), the steps to the one before and the one after,
 * and [onClose], which by default empties the field. The Search key of the keyboard steps to
 * the next one.
 */
@Composable
fun YamlFindField(find: YamlFind, modifier: Modifier = Modifier, focus: FocusRequester? = null, onClose: (() -> Unit)? = null) {
  val found = find.found
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.padding(start = 16.dp, end = 4.dp))
      TextField(
        value = find.query,
        onValueChange = { find.query = it },
        placeholder = { Text(stringResource(R.string.find_placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { find.next() }),
        colors =
          TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
          ),
        modifier = Modifier.weight(1f).then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
      )
      if (find.query.isNotEmpty()) {
        Text(
          if (found.size == 0) stringResource(R.string.find_none) else stringResource(R.string.find_position, find.current + 1, found.size),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
        IconButton(onClick = find::previous, enabled = found.size > 0) { Icon(painterResource(R.drawable.ic_chevron), contentDescription = stringResource(R.string.find_previous), modifier = Modifier.rotate(-90f)) }
        IconButton(onClick = find::next, enabled = found.size > 0) { Icon(painterResource(R.drawable.ic_chevron), contentDescription = stringResource(R.string.find_next), modifier = Modifier.rotate(90f)) }
      }
      if (find.query.isNotEmpty() || onClose != null) {
        IconButton(onClick = onClose ?: { find.query = "" }) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.find_close)) }
      }
    }
  }
}

/**
 * Marks, behind a text, the occurrences of [find] on screen, and outlines the one in hand. They
 * are drawn, not styled into the text, so a step or a letter typed lays nothing out again.
 */
@Composable
fun Modifier.yamlFindMarks(find: YamlFind): Modifier {
  val mark = MaterialTheme.colorScheme.primaryContainer
  val hand = MaterialTheme.colorScheme.primary
  return drawBehind {
    val layout = find.layout ?: return@drawBehind
    val found = find.found
    val shown = find.shown() ?: return@drawBehind
    val length = layout.layoutInput.text.length
    for (i in found.within(shown.first, shown.last + 1)) {
      val start = find.mapping.originalToTransformed(found.starts[i])
      val end = find.mapping.originalToTransformed(found.starts[i] + found.length)
      if (end > length) break
      val path = layout.getPathForRange(start, end)
      drawPath(path, mark)
      if (i == find.current) drawPath(path, hand, style = Stroke(HAND_STROKE.toPx()))
    }
  }
}

/**
 * The same marks behind one line of the text, the characters from [start] to [end] of it, laid
 * out on its own as [layout] gives it.
 */
@Composable
fun Modifier.yamlFindMarks(find: YamlFind, start: Int, end: Int, layout: () -> TextLayoutResult?): Modifier {
  val mark = MaterialTheme.colorScheme.primaryContainer
  val hand = MaterialTheme.colorScheme.primary
  return drawBehind {
    val found = find.found
    val marks = found.within(start, end)
    if (marks.isEmpty()) return@drawBehind
    val l = layout() ?: return@drawBehind
    val length = l.layoutInput.text.length
    for (i in marks) {
      val from = (found.starts[i] - start).coerceAtLeast(0)
      val to = (found.starts[i] + found.length - start).coerceAtMost(length)
      if (from >= to) continue
      val path = l.getPathForRange(from, to)
      drawPath(path, mark)
      if (i == find.current) drawPath(path, hand, style = Stroke(HAND_STROKE.toPx()))
    }
  }
}

/** Where the occurrence in hand is in the text, in the text's own pixels; null when there is none or the text is not laid out. */
internal fun YamlFind.place(): Rect? {
  val l = layout ?: return null
  val start = found.starts.getOrNull(current)?.let(mapping::originalToTransformed) ?: return null
  if (start >= l.layoutInput.text.length) return null
  return l.getBoundingBox(start)
}

/**
 * Ties [find] to a text that scrolls both ways, [above] pixels under the top of what scrolls:
 * what is on screen is read from [vertical], and the occurrence in hand is brought into view,
 * sideways too when its line is longer than the screen.
 */
@Composable
fun YamlFindScroll(find: YamlFind, vertical: ScrollState, sideways: ScrollState, above: Float) {
  LaunchedEffect(find, vertical, above) { find.visible = { (vertical.value - above)..(vertical.value - above + vertical.viewportSize) } }
  LaunchedEffect(find.jump) {
    val at = find.place() ?: return@LaunchedEffect
    val part = find.visible()
    if (at.top < part.start || at.bottom > part.endInclusive) vertical.scrollTo((at.top + above - vertical.viewportSize / 3).toInt())
    if (at.left < sideways.value || at.right > sideways.value + sideways.viewportSize) sideways.scrollTo((at.left - sideways.viewportSize / 4).toInt())
  }
}

/** Typing in a row is searched once it pauses. */
private const val FIND_AFTER_MS = 150L

private val HAND_STROKE = 2.dp
