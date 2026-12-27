package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import casa.nerds.lookout.ui.components.NoImeLearning
import casa.nerds.lookout.ui.components.UnderLock
import casa.nerds.lookout.ui.components.foldHalf
import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import casa.nerds.lookout.ui.components.copyToClipboard
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.kube.InlineCredentials
import casa.nerds.lookout.kube.EditHistory
import casa.nerds.lookout.kube.Typed
import casa.nerds.lookout.kube.YamlComplete
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.kube.YamlPath
import casa.nerds.lookout.kube.YamlProblem
import casa.nerds.lookout.kube.YamlRead
import casa.nerds.lookout.kube.YamlSuggestion
import casa.nerds.lookout.kube.YamlTyping
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.highlightYamlRange
import casa.nerds.lookout.ui.components.Edge
import casa.nerds.lookout.ui.components.StatusBarFill
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.edgeLine
import casa.nerds.lookout.ui.components.inUseFill
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.store.KeptDraft
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * A YAML text being written: [base], the object it was opened on without what the API server
 * owns, the text and its selection, and its undo history. [text] is what it opens on, [typed]
 * what a person made of it before the process ended, at [keptAt] (epoch milliseconds).
 */
class YamlDraft(base: JsonObject, text: String = YamlEdit.write(base), val ghosts: YamlGhosts? = null, private val typed: String = text, private val keptAt: Long? = null) {
  var base by mutableStateOf(base)
    private set

  /** The object the text was written from, also once it is held against a newer one: its words for credentials are of that one. */
  var written: JsonObject = base
    private set

  var value by mutableStateOf(TextFieldValue(typed))
    private set

  private var history = EditHistory(typed())

  /** Whether the text is still the one the editor opened on. */
  val untouched: Boolean get() = value.text == opened

  private var opened = text

  /** When the text on screen was typed, for one that outlived the process and was not typed in since. */
  val reopenedAt: Long? get() = keptAt.takeIf { value.text == typed && !untouched }

  /** What to keep of the text on disk; null when nothing was typed. */
  fun kept(): KeptDraft? = if (untouched) null else KeptDraft(value.text, opened, base, ghosts?.hints)

  val canUndo: Boolean get() = revision.let { history.canUndo }
  val canRedo: Boolean get() = revision.let { history.canRedo }

  /** Moves with the history, which is not observable itself. */
  private var revision by mutableStateOf(0)

  /** What a person typed or selected. A line break typed gets the indent of the line above. */
  fun type(typed: TextFieldValue) {
    val next = ghosts?.snap(value, typed) ?: typed
    val after = Typed(next.text, next.selection.min, next.selection.max)
    val indented = if (next.text != value.text) YamlTyping.newline(typed(), after) else null
    value = if (indented != null) TextFieldValue(indented.text, TextRange(indented.start)) else next
    record()
  }

  /** What a key of the bar does to the text and its selection. */
  fun key(change: (Typed) -> Typed) = show(change(typed()))

  fun undo() = history.undo()?.let { show(it, record = false) }

  fun redo() = history.redo()?.let { show(it, record = false) }

  /** Moves each time [goTo] puts the cursor somewhere to look at, also where it already was. */
  var jump by mutableIntStateOf(0)
    private set

  /** The cursor at the start of line [line], counted from 1, or after its `key: ` when the line shows a hint; the editor brings it into view. */
  fun goTo(line: Int) {
    val at = ghosts?.of(value.text)?.firstOrNull { it.line == line }?.offset ?: YamlTyping.offsetOfLine(value.text, line)
    value = value.copy(selection = TextRange(at))
    jump++
  }

  /** Holds the text against [live], the object as the cluster has it now, or what is left of it for the text to win over ([YamlEdit.won]). Without [keepText] the text becomes that object's and the history starts again. */
  fun rebase(live: JsonObject, keepText: Boolean) {
    base = live
    if (!keepText) {
      written = live
      value = TextFieldValue(YamlEdit.write(live))
      opened = value.text
      history = EditHistory(typed())
      revision++
    }
  }

  private fun typed() = Typed(value.text, value.selection.min, value.selection.max)

  private fun show(t: Typed, record: Boolean = true) {
    value = TextFieldValue(t.text, TextRange(t.start, t.end))
    if (record) record() else revision++
  }

  private fun record() {
    history.push(typed(), System.currentTimeMillis())
    revision++
  }
}

/**
 * The whole object as YAML to edit, over the full screen: line numbers, lines that do not wrap,
 * and above the keyboard the keys it hides and Review. The text is read as it is typed: where
 * it stops being YAML, or names another object, is pointed at by its line and nothing can be
 * sent. [live] is the object as the page reads it now; when it holds another value where the text
 * changes one, the editor says so and lets the person keep the text or start over. [onReview]
 * gets the object as written, to check and confirm in [ConfirmWrite]. Once the object is [gone]
 * from the cluster there is nothing to send to: the text stays, to be copied.
 */
@Composable
fun YamlEditor(draft: YamlDraft, name: String, live: JsonObject, gone: Boolean = false, onClose: () -> Unit, onReview: (edited: JsonObject) -> Unit) {
  var read by remember { mutableStateOf<Pair<String, YamlRead>?>(null) }
  val text = draft.value.text
  val base = draft.base
  LaunchedEffect(text, base) {
    // Typing in a row is read once it pauses.
    delay(READ_AFTER_MS)
    read = text to withContext(Dispatchers.Default) { YamlEdit.read(text, base, draft.written) }
  }
  // A read of an earlier text says nothing about this one.
  val current = read?.takeIf { it.first == text }?.second
  val bad = current as? YamlRead.Bad
  val edited = (current as? YamlRead.Ok)?.obj?.takeIf { it != base }
  val changed = remember(live, base) { live != base }
  // Nothing typed yet: the editor follows the cluster.
  LaunchedEffect(changed, draft.untouched) { if (changed && draft.untouched) draft.rebase(live, keepText = false) }
  // The last text that read as an object: the notice stays as it is while a line is being typed.
  val written = (read?.second as? YamlRead.Ok)?.obj
  var clash by remember { mutableStateOf(false) }
  LaunchedEffect(live, base, written) { clash = changed && if (written == null) clash else withContext(Dispatchers.Default) { !YamlEdit.fits(live, base, written) } }
  val problem = bad?.let { b -> b.line to yamlProblemText(b.problem, b.line) }
  YamlEditorWindow(draft, stringResource(R.string.edit_yaml), name, problem, hint = null, canReview = edited != null && !gone, onClose = onClose, onReview = {
    edited?.let(onReview)
    null
  }) {
    if (gone) {
      val context = LocalContext.current
      Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp)) {
          Text(stringResource(R.string.yaml_gone), style = MaterialTheme.typography.bodyMedium)
          TextButton(onClick = { copyToClipboard(context, "YAML", draft.value.text) }, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_gone_copy)) }
        }
      }
    } else if (clash && !draft.untouched) {
      Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp)) {
          Text(stringResource(R.string.yaml_changed), style = MaterialTheme.typography.bodyMedium)
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { draft.rebase(live, keepText = false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_start_over)) }
            TextButton(onClick = { draft.rebase(if (written == null) live else YamlEdit.won(live, base, written), keepText = true) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_keep_text)) }
          }
        }
      }
    }
  }
}

/** [p] in words, at [line] (counted from 1; null when the parser does not say where). */
@Composable
internal fun yamlProblemText(p: YamlProblem, line: Int?): String =
  when (p) {
    is YamlProblem.Syntax -> stringResource(R.string.yaml_bad_syntax, line ?: 1, p.message)
    is YamlProblem.Character -> stringResource(R.string.yaml_bad_character, line ?: 1, "%04X".format(p.codePoint))
    is YamlProblem.Unreadable -> stringResource(R.string.yaml_bad_unreadable, p.message)
    YamlProblem.TooDeep -> stringResource(R.string.yaml_bad_too_deep)
    YamlProblem.NotAnObject -> stringResource(R.string.yaml_bad_root, line ?: 1)
    is YamlProblem.Identity -> stringResource(R.string.yaml_bad_identity, line ?: 1, p.field, p.expected)
    YamlProblem.Hidden -> stringResource(R.string.yaml_bad_hidden, line ?: 1)
  }

/**
 * The half of the window an editor keeps to in a book, the one of the pane that opened it, so no
 * line bends over the hinge; null for the whole window. Read outside the editor's own window.
 */
@Composable
internal fun editorHalf(): Pair<Dp, Dp>? {
  val pane = LocalPane.current
  val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
  return pane.span?.let { span -> pane.fold?.takeIf { pane.book }?.let { foldHalf(window, span.first, span.second, it) } }
}

/**
 * The ground of an editor that covers the screen in a dialog window of its own: it covers the
 * tabs and the status bar, so it carries the cluster's color on both itself, clear of the system
 * bars and of the keyboard. [half] is the part of the window it keeps to ([editorHalf]); a tap on
 * the other, dimmed, is [onOutside]. The keys of a hardware keyboard stay in this window, so it
 * hears Ctrl+F itself: [onFind].
 */
@Composable
internal fun EditorFrame(half: Pair<Dp, Dp>?, onOutside: () -> Unit, onFind: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
  val background = MaterialTheme.colorScheme.surface
  val view = LocalView.current
  val fill = inUseFill()
  val dialogWindow = (view.parent as? DialogWindowProvider)?.window
  SideEffect {
    // The dialog is a window of its own: it resizes for the keyboard and takes the page's bar icons.
    dialogWindow?.let { window ->
      @Suppress("DEPRECATION") window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
      WindowCompat.getInsetsController(window, view).apply {
        isAppearanceLightStatusBars = fill == null && background.luminance() > 0.5f
        isAppearanceLightNavigationBars = background.luminance() > 0.5f
      }
    }
  }
  Box(Modifier.fillMaxSize().then(if (fill == null) Modifier else Modifier.edgeLine(fill, Edge.BOTTOM))) {
    if (half != null) Box(Modifier.fillMaxSize().pointerInput(onOutside) { detectTapGestures { onOutside() } })
    Surface(color = background, modifier = half?.let { (start, end) -> Modifier.fillMaxHeight().offset(x = start).width(end - start) } ?: Modifier.fillMaxSize()) {
      val keys =
        if (onFind == null) Modifier
        else
          Modifier.onPreviewKeyEvent { event ->
            val asked = event.isCtrlPressed && event.key == Key.F
            if (asked && event.type == KeyEventType.KeyDown) onFind()
            asked
          }
      Column(Modifier.systemBarsPadding().imePadding().then(keys), content = content)
    }
    fill?.let { StatusBarFill(it, dialogWindow, view) }
  }
}

/** No taller than [share] of the height its column has left. */
private fun Modifier.atMost(share: Float): Modifier =
  layout { measurable, constraints ->
    val placeable = measurable.measure(if (constraints.hasBoundedHeight) constraints.copy(maxHeight = (constraints.maxHeight * share).roundToInt()) else constraints)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
  }

/**
 * The frame of a YAML editor over the full screen: [title] and [name] in its header with Close
 * and Find, the text with its line numbers, [problem] (the line, when known, and what is wrong) or else
 * [hint] above the keys, and Review, on only when [canReview]. Review calls [onReview], which
 * returns the line to put the cursor on instead of going on, or null. [banner] shows under the
 * header, and scrolls past a share of the room so the text keeps the most of it. Leaving a text that was typed in asks first.
 */
@Composable
internal fun YamlEditorWindow(draft: YamlDraft, title: String, name: String, problem: Pair<Int?, String>?, hint: String?, canReview: Boolean, onClose: () -> Unit, onReview: () -> Int?, banner: @Composable () -> Unit) {
  var leaving by remember { mutableStateOf(false) }
  val close = { if (draft.untouched) onClose() else leaving = true }
  val find = rememberYamlFind(draft.value.text)
  var finding by remember { mutableStateOf(false) }
  // The keys of the line asked about, while the sheet of its field is open.
  var describing by remember { mutableStateOf<List<String>?>(null) }
  val describe = { at: Int -> describing = YamlPath.at(draft.value.text, at) }
  val half = editorHalf()

  UnderLock {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
      val keyboard = LocalSoftwareKeyboardController.current
      val focusManager = LocalFocusManager.current
      val focus = remember { FocusRequester() }
      val field = remember { FocusRequester() }
      // The keyboard goes before the leave question opens, so the question opens where it stays.
      val density = LocalDensity.current
      val ime = WindowInsets.ime
      val keyboardDown by remember(ime, density) { derivedStateOf { ime.getBottom(density) == 0 } }
      // A keyboard that never leaves (a hardware keyboard's toolbar keeps an inset) must not hide the question.
      var keyboardWaited by remember { mutableStateOf(false) }
      LaunchedEffect(leaving) {
        keyboardWaited = false
        if (leaving) {
          delay(KEYBOARD_WAIT_MS)
          keyboardWaited = true
        }
      }
      val ask = {
        if (!draft.untouched) {
          keyboard?.hide()
          focusManager.clearFocus()
        }
        close()
      }
      // A manifest of a Secret, or of a kind that takes a credential in clear, is one from the word that names it.
      val secret = remember(draft.value.text) { InlineCredentials.mayShow(draft.value.text) }
      SecureWindow(secret)
      EditorFrame(half, onOutside = ask, onFind = { if (finding) field.requestFocus() else finding = true }) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = ask) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.yaml_close)) }
          Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Selectable { Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
          }
          IconButton(onClick = { finding = !finding }) { Icon(painterResource(R.drawable.ic_search), contentDescription = stringResource(R.string.find_placeholder)) }
        }
        if (finding) {
          LaunchedEffect(Unit) { field.requestFocus() }
          YamlFindField(find, Modifier.padding(horizontal = 16.dp), focus = field) {
            finding = false
            find.query = ""
          }
        }
        draft.reopenedAt?.let { at ->
          Text(
            stringResource(R.string.yaml_reopened, agoPhrase(Instant.ofEpochMilli(at), rememberNow())),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 8.dp),
          )
        }
        Column(Modifier.atMost(BANNER_SHARE).verticalScroll(rememberScrollState())) { banner() }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.weight(1f)) { SensitiveCopies(secret) { Editor(draft.value, draft::type, draft.jump, draft.ghosts, problem?.first, focus, find, describe, Modifier.fillMaxSize()) } }
        if (problem == null && hint != null) {
          Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 8.dp))
        }
        problem?.let { (line, message) ->
          // A tap puts the cursor on the line, which scrolls it into view.
          val goTo =
            line?.let { at ->
              Modifier.clickable(onClickLabel = stringResource(R.string.yaml_go_to_line)) {
                draft.goTo(at)
                val _ = runCatching { focus.requestFocus() }
              }
            } ?: Modifier
          Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier =
              Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.errorContainer)
                .then(goTo)
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
          )
        }
        // What the schema of the text's kind allows at the cursor, one tap away. The row keeps its height while the schema is
        // known, so the text does not jump as the cursor moves between places with and without suggestions.
        val suggestions = rememberSuggestions(draft.value)
        if (suggestions != null) {
          Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).background(MaterialTheme.colorScheme.surfaceContainer).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            suggestions.second.forEach { s ->
              SuggestionChip(
                onClick = {
                  // A tap on a chip of a text that changed since does nothing: its places are those of the old text.
                  draft.key { t -> if (t.text != suggestions.first) t else Typed(t.text.replaceRange(s.start, s.end, s.insert), s.start + s.insert.length) }
                },
                label = { Text(s.label, fontFamily = Mono, maxLines = 1) },
              )
            }
          }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Row(Modifier.padding(start = 2.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
              Key("⇤", stringResource(R.string.yaml_key_outdent)) { draft.key(YamlTyping::outdent) }
              Key("⇥", stringResource(R.string.yaml_key_indent)) { draft.key(YamlTyping::indent) }
              listOf("-", ":", "\"", "'").forEach { c -> Key(c, c) { draft.key { YamlTyping.insert(it, if (c == "-" || c == ":") "$c " else c) } } }
              Key("?", stringResource(R.string.field_describe)) { describe(draft.value.selection.min) }
              Key("↶", stringResource(R.string.yaml_key_undo), enabled = draft.canUndo) { draft.undo() }
              Key("↷", stringResource(R.string.yaml_key_redo), enabled = draft.canRedo) { draft.redo() }
            }
            Button(enabled = canReview, onClick = { onReview()?.let { at -> draft.goTo(at); val _ = runCatching { focus.requestFocus() } } }, modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_review)) }
          }
        }
      }
      // The sheet takes the keyboard away; the text gets it back once the sheet's window is gone, when it had it.
      var keyboardWasUp by remember { mutableStateOf(false) }
      LaunchedEffect(describing != null) { if (describing != null) keyboardWasUp = !keyboardDown }
      var refocus by remember { mutableStateOf(false) }
      LaunchedEffect(refocus) {
        if (!refocus) return@LaunchedEffect
        withFrameNanos {}
        val _ = runCatching { focus.requestFocus() }
        keyboard?.show()
        refocus = false
      }
      describing?.let { keys ->
        FieldSheet(keys, describedKind(draft.value.text), onDismiss = {
          describing = null
          refocus = keyboardWasUp
        })
      }
      if (leaving && (keyboardDown || keyboardWaited)) {
        PaneDialog(
          onDismissRequest = { leaving = false },
          title = { Text(stringResource(R.string.yaml_leave_title)) },
          confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.yaml_leave_discard)) } },
          dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.yaml_leave_stay)) } },
        )
      }
    }
  }
}

/**
 * The text with its line numbers. Both scroll up and down together; the text alone scrolls sideways, so the numbers stay.
 * A field lays out and draws every line it holds on each frame, the cursor's blink included: it holds the lines around
 * those on screen ([LineWindow]), and the height of the others stands above and under it. The window follows the
 * scroll, and the cursor while the field has it; a scroll too far from the cursor takes the keyboard away. The view keeps
 * to the cursor until a person scrolls ([CursorFollow]), and goes to it when [jump] moves.
 *
 * On the text field that takes a value: the undo history ([YamlDraft]), the window of lines that
 * is laid out and the hints drawn into the text are built on it.
 */
@Suppress("DEPRECATION")
@Composable
private fun Editor(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, jump: Int, ghosts: YamlGhosts?, badLine: Int?, focus: FocusRequester, find: YamlFind, onDescribe: (Int) -> Unit, modifier: Modifier) {
  val scheme = MaterialTheme.colorScheme
  val colors = LookoutTheme.colors
  val density = LocalDensity.current
  val style = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono, color = scheme.onSurface)
  val measurer = rememberTextMeasurer()
  // As laid out, in whole pixels: the style's height has a fraction, which adds up to lines far down a long text.
  val lineHeight = remember(style, density) { measurer.measure("0\n0\n0", style).let { it.getLineTop(2) - it.getLineTop(1) } }
  // Every character of the font has the same width: the widest line and a place in a line are counted in it.
  val column = remember(style, density) { measurer.measure("0".repeat(COLUMNS), style).size.width.toFloat() / COLUMNS }
  val text = value.text
  val lines = remember(text) { text.count { it == '\n' } + 1 }
  val widest = remember(text) { text.splitToSequence('\n').maxOf { it.length } }
  val ghostStyle = SpanStyle(color = colors.textTertiary)
  val pad = 8.dp
  val padPx = with(density) { pad.toPx() }
  val describe = stringResource(R.string.field_describe)
  val vertical = rememberScrollState()
  val sideways = rememberScrollState()
  val focusManager = LocalFocusManager.current
  var focused by remember { mutableStateOf(false) }
  val cursorLine = remember(text, value.selection.end) { lineAt(text, value.selection.end) }
  var window by remember { mutableStateOf(LineWindow(0, WINDOW_AROUND * 2)) }
  // A cursor put out of the window (a problem's line, an undo) brings it along.
  val placed = remember { mutableIntStateOf(cursorLine) }
  val moved = placed.intValue != cursorLine
  val shown = window.within(lines).let { w -> if ((focused || moved) && cursorLine !in w) LineWindow.around(cursorLine, cursorLine + 1, WINDOW_AROUND, lines) else w }
  val follow = remember { CursorFollow() }
  SideEffect {
    follow.put(value)
    placed.intValue = cursorLine
    if (shown != window) window = shown
  }
  val range = remember(text, shown, lines) { shown.range(text, lines) }
  val part = remember(value, range) { windowOf(value, range) }
  val topPx = shown.first * lineHeight
  val top = with(density) { topPx.toDp() }
  val under = with(density) { ((lines - shown.end) * lineHeight).toDp() }
  val numbers = remember(shown) { (shown.first + 1..shown.end).joinToString("\n") }
  val highlight =
    remember(scheme, ghosts, ghostStyle, text, range) {
      val held = text.substring(range.min, range.max)
      val hints = ghosts?.of(text).orEmpty().filter { it.offset in range.min..range.max }.map { it.copy(offset = it.offset - range.min) }
      val mapping = ghosts?.mapping(held, hints) ?: OffsetMapping.Identity
      val lit = highlightYamlRange(text, scheme, range.min, range.max)
      val drawn = TransformedText(ghosts?.drawn(lit, hints, ghostStyle) ?: lit, mapping)
      // Find marks and the cursor's place are read on the drawn text of the window, hints included.
      find.mapping = windowMapping(mapping, range.min, held.length)
      VisualTransformation { t -> if (t.text == held) drawn else TransformedText(t, OffsetMapping.Identity) }
    }
  val following by rememberUpdatedState(Triple(lines, focused, cursorLine))
  LaunchedEffect(vertical, lineHeight, padPx) {
    snapshotFlow { ((vertical.value - padPx) / lineHeight).toInt().coerceAtLeast(0) to ceil((vertical.value - padPx + vertical.viewportSize) / lineHeight).toInt() }
      .collect { (from, to) ->
        val (count, hasFocus, cursor) = following
        val w = window
        val near = (from < w.first + WINDOW_EDGE && w.first > 0) || (to > w.end - WINDOW_EDGE && w.end < count)
        if (!near) return@collect
        var next = LineWindow.around(from, to, WINDOW_AROUND, count)
        if (hasFocus) {
          val withCursor = LineWindow.around(minOf(from, cursor), maxOf(to, cursor + 1), WINDOW_AROUND, count)
          if (withCursor.count <= WINDOW_MOST) next = withCursor else focusManager.clearFocus()
        }
        window = next
      }
  }
  // Read through a state, so the marks drawn from it follow a window that moved.
  val textTop by rememberUpdatedState(padPx + topPx)
  LaunchedEffect(find, vertical) { find.visible = { (vertical.value - textTop)..(vertical.value - textTop + vertical.viewportSize) } }
  // A finger and a mouse wheel only: a scroll that brings the cursor into view tells itself as one of a person's to a nested scroll.
  LaunchedEffect(follow, vertical, sideways) { merge(vertical.interactionSource.interactions, sideways.interactionSource.interactions).collect { if (it is DragInteraction.Start) follow.scrolled() } }
  // Brings the character at [at] of [t] into view, sideways too when its line is longer than the screen.
  suspend fun reveal(t: String, at: Int) {
    val y = padPx + lineAt(t, at) * lineHeight
    if (!shows(y, y + lineHeight, vertical.value, vertical.viewportSize)) vertical.scrollTo((y - vertical.viewportSize / 3).toInt())
    val x = (at - t.lastIndexOf('\n', at - 1) - 1) * column
    if (!shows(x, x + column, sideways.value, sideways.viewportSize)) sideways.scrollTo((x - sideways.viewportSize / 4).toInt())
  }
  val current by rememberUpdatedState(value)
  LaunchedEffect(find.jump) { find.found.starts.getOrNull(find.current)?.let { reveal(current.text, it) } }
  LaunchedEffect(jump) {
    if (jump == 0) return@LaunchedEffect
    follow.on = true
    reveal(current.text, current.selection.end)
  }
  // The keyboard opening or a problem line showing shortens the editor after the cursor was put: the line typed on stays in
  // view. One a person scrolled away from stays where it is.
  LaunchedEffect(vertical.viewportSize, focused) {
    val before = follow.viewport
    follow.viewport = vertical.viewportSize
    if (!focused || vertical.viewportSize == 0) return@LaunchedEffect
    val y = padPx + cursorLine * lineHeight
    if (!follow.on && !shows(y, y + lineHeight, vertical.value, before)) return@LaunchedEffect
    scrollToShow(y, y + lineHeight, vertical.value, vertical.viewportSize)?.let { vertical.scrollTo(it) }
  }
  CompositionLocalProvider(LocalBringIntoViewSpec provides follow) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
      val width = maxWidth
      val height = maxHeight
      Row(
        Modifier.fillMaxSize()
          .pointerInput(follow) {
            awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Scroll) follow.scrolled() }
          }
          .verticalScroll(vertical)
          .drawBehind {
            // The line a problem is on, marked across the whole width.
            if (badLine != null) drawRect(scheme.errorContainer, Offset(0f, pad.toPx() + (badLine - 1) * lineHeight), Size(size.width, lineHeight))
          }
      ) {
        Text(
          numbers,
          style = style.copy(color = scheme.onSurfaceVariant, textAlign = TextAlign.End),
          // Up to a few hundred numbers in one text: nothing to read out.
          modifier = Modifier.clearAndSetSemantics {}.padding(start = 8.dp, end = 8.dp, top = pad + top, bottom = pad + under).widthIn(min = with(density) { (column * lines.toString().length).toDp() }),
        )
        Box(Modifier.weight(1f).horizontalScroll(sideways)) {
          // A YAML object holds names, paths and keys: the keyboard suggests and learns none of them.
          NoImeLearning {
            BasicTextField(
              value = part,
              onValueChange = { typed ->
                // The window keeps its first line and takes the lines the field now holds, so the text around it stays.
                window = LineWindow(shown.first, typed.text.count { it == '\n' } + 1)
                onChange(withWindow(value, range, typed))
              },
              textStyle = style,
              cursorBrush = SolidColor(scheme.primary),
              visualTransformation = highlight,
              onTextLayout = { find.layout = it },
              keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
              // At least as wide as the screen and the widest line, and as high as the screen once the last line is in, so a tap
              // right of a short line or under a short text lands in the field.
              modifier =
                Modifier.padding(top = top, bottom = under)
                  .widthIn(min = maxOf(width, with(density) { (widest * column).toDp() } + 24.dp))
                  .heightIn(min = if (shown.end >= lines) height else 0.dp)
                  .focusRequester(focus)
                  .onFocusChanged { focused = it.isFocused }
                  // The text menu says what the field of the cursor's line, or the selection's first, is.
                  .appendTextContextMenuComponents {
                    item(DescribeItem, describe) {
                      onDescribe(value.selection.min)
                      close()
                    }
                  }
                  .padding(end = 24.dp, top = pad, bottom = pad)
                  .yamlFindMarks(find),
            )
          }
        }
      }
    }
  }
}

/**
 * Whether the editor's view keeps to the cursor: from when the cursor is put somewhere or the text changes until a person
 * scrolls. The field asks for its cursor to be brought into view each time it lays out other lines, which a scroll makes it
 * do as the window moves: once a person scrolled, those requests move nothing.
 */
internal class CursorFollow : BringIntoViewSpec {
  var on = true

  /** The height of the view when its cursor was last held against it. */
  var viewport = 0

  private var text = ""
  private var selection = TextRange.Zero

  /** Takes the [value] on screen: another text or another place of the cursor is followed again. */
  fun put(value: TextFieldValue) {
    if (value.selection != selection || value.text != text) on = true
    text = value.text
    selection = value.selection
  }

  /** A person scrolls. */
  fun scrolled() {
    on = false
  }

  override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = if (on) super.calculateScrollDistance(offset, size, containerSize) else 0f
}

/** [inside], the mapping of the drawn text of a window that starts at [start] of the text and holds [length] characters, from and to places of the whole text. */
@Suppress("DEPRECATION")
private fun windowMapping(inside: OffsetMapping, start: Int, length: Int): OffsetMapping =
  object : OffsetMapping {
    override fun originalToTransformed(offset: Int): Int = inside.originalToTransformed((offset - start).coerceIn(0, length))

    override fun transformedToOriginal(offset: Int): Int = inside.transformedToOriginal(offset) + start
  }

/**
 * The fields and values the schema of the kind [typed] names suggests at its cursor
 * ([YamlComplete]), worked out off the main thread once the cursor rests, with the text they
 * were worked out for; none while a selection is held, or while the text or the cursor moved
 * since. Null while the schema is not read, or when nothing describes the kind.
 */
@Composable
private fun rememberSuggestions(typed: TextFieldValue): Pair<String, List<YamlSuggestion>>? {
  val named = remember(typed.text) { describedKind(typed.text) }
  val schema = rememberKindSchema(named)
  val found by
    produceState(Triple("", -1, emptyList<YamlSuggestion>()), typed.text, typed.selection, schema) {
      if (schema == null || !typed.selection.collapsed) return@produceState
      delay(SUGGEST_AFTER_MS)
      value = Triple(typed.text, typed.selection.start, withContext(Dispatchers.Default) { YamlComplete.at(typed.text, typed.selection.start, schema) })
    }
  if (schema == null) return null
  val (text, cursor, list) = found
  return typed.text to if (text == typed.text && cursor == typed.selection.start && typed.selection.collapsed) list else emptyList()
}

/** One key of the bar above the keyboard, [label] on it and [name] for a screen reader. Touching it leaves the keyboard up. */
@Composable
private fun RowScope.Key(label: String, name: String, enabled: Boolean = true, press: () -> Unit) {
  val pressed by rememberUpdatedState(press)
  val on by rememberUpdatedState(enabled)
  Box(
    Modifier.weight(1f)
      .height(48.dp)
      .padding(vertical = 4.dp)
      .clip(Corners.inset)
      .background(MaterialTheme.colorScheme.surfaceContainerHighest)
      .semantics {
        role = Role.Button
        contentDescription = name
        if (!enabled) disabled()
        onClick {
          if (on) pressed()
          true
        }
      }
      .pointerInput(Unit) { detectTapGestures(onTap = { if (on) pressed() }) },
    contentAlignment = Alignment.Center,
  ) {
    Text(label, fontFamily = Mono, style = MaterialTheme.typography.titleLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else LookoutTheme.colors.textTertiary, maxLines = 1, softWrap = false)
  }
}

/**
 * Where to scroll a viewport of [viewport] pixels, scrolled to [scroll], so [top] to [bottom]
 * (in the pixels of what scrolls) shows whole, moving as little as it can; null when it shows.
 */
internal fun scrollToShow(top: Float, bottom: Float, scroll: Int, viewport: Int): Int? =
  when {
    top < scroll -> top.toInt()
    bottom > scroll + viewport -> ceil(bottom - viewport).toInt()
    else -> null
  }

/** Whether [top] to [bottom] shows whole in a viewport of [viewport] pixels scrolled to [scroll]. */
internal fun shows(top: Float, bottom: Float, scroll: Int, viewport: Int): Boolean = top >= scroll && bottom <= scroll + viewport

private const val READ_AFTER_MS = 250L

/** The most a banner takes of the height left under the header. */
private const val BANNER_SHARE = 0.4f

/** How many lines the editor's field holds above and under those on screen, and around the cursor. */
private const val WINDOW_AROUND = 150

/** How close to the end of the window the screen comes before the window moves. */
private const val WINDOW_EDGE = 50

/** The most lines the field holds to keep both the screen and the cursor: past it, the keyboard goes. */
private const val WINDOW_MOST = 1500

/** How many characters measure the width of one. */
private const val COLUMNS = 100

/** How long the cursor rests before the suggestions at it are worked out. */
private const val SUGGEST_AFTER_MS = 100L

/** The key of Describe in the text menu. */
private data object DescribeItem

/** How long the YAML leave question waits for the keyboard to go before it opens anyway. */
private const val KEYBOARD_WAIT_MS = 700L
