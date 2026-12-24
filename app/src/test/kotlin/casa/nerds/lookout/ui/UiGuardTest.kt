package casa.nerds.lookout.ui

import casa.nerds.lookout.text.MainSources
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A rule of `docs/ui.md` that can be read off the sources: [quote] is its sentence on the page, under [section]. */
enum class UiRule(val section: String, val quote: String) {
  THEME_COLOR("Color", "A screen takes colors from the theme tokens only"),
  FILL("Color, rule 7", "A status fill is for a banner and for a notice; never for an item of a list, a chip or a pill."),
  FONT_SIZE("Type", "A screen names a slot and never a size, a weight or a family other than `Mono`"),
  FONT_WEIGHT("Type", "A screen names a slot and never a size, a weight or a family other than `Mono`"),
  FONT_FAMILY("Type", "A screen names a slot and never a size, a weight or a family other than `Mono`"),
  SPACING("Spacing", "One scale, in dp: 2, 4, 8, 12, 16, 24. A value outside it is a mistake."),
  RADIUS("Corners", "a screen names the role and never a radius."),
  MATERIAL_BUTTON("Corners", "which give Material's buttons the corners of a control; a screen never imports Material's own."),
  BARE_SWITCH("Switch rows", "A screen never puts a `Switch` next to a label itself"),
  ICON_SIZE("Icons", "Shown at 24 dp in a header, the navigation bar and an icon button, at 20 dp inside a row, a chip or a button with words."),
  NEVER("Never", "Gradients, shadows, blur, glow."),
  LETTER_SPACING("Never", "Uppercase labels, letter-spaced eyebrows, a number in front of a title."),
  PLAIN_TITLE("Sheets", "Its title is a heading for a screen reader (`SheetTitle`)"),
  UNHEARD_ANSWER("Sheets", "what its button answers in red is read out at once (`AnswerError`)"),
  BARE_EMPTY("Loading, empty and failed", "Never a bare sentence, a button under it, an illustration or a heading."),
}

data class UiFinding(val file: String, val line: Int, val rule: UiRule, val what: String) {
  override fun toString() = "$file:$line: $what (${rule.section}: \"${rule.quote}\")"
}

/**
 * Reads Kotlin sources, by their path from the package root, for what breaks a [UiRule].
 * Comments and the text of strings are not read. `ui/theme/` is where the values live, so it is
 * not read either.
 */
class UiScan(private val sources: Map<String, String>) {
  fun findings(): List<UiFinding> = sources.filterKeys { !it.startsWith(THEME) }.flatMap { (file, text) -> scan(file, text) }

  private fun scan(file: String, text: String): List<UiFinding> {
    val code = codeOf(text)
    val found = mutableListOf<UiFinding>()
    fun add(at: Int, rule: UiRule, what: String) {
      found += UiFinding(file, code.lineAt(at), rule, what)
    }
    fun each(regex: Regex, rule: UiRule, what: (MatchResult) -> String = { it.value }) = regex.findAll(code).forEach { add(it.range.first, rule, what(it)) }

    each(HEX_COLOR, UiRule.THEME_COLOR)
    each(NAMED_COLOR, UiRule.THEME_COLOR)
    each(FILL, UiRule.FILL)
    each(FONT_SIZE, UiRule.FONT_SIZE)
    each(SP, UiRule.FONT_SIZE)
    each(FONT_WEIGHT, UiRule.FONT_WEIGHT)
    each(FONT_FAMILY, UiRule.FONT_FAMILY)
    each(RADIUS, UiRule.RADIUS)
    each(NEVER, UiRule.NEVER)
    LETTER_SPACING.findAll(code).filter { it.groupValues[1].toDouble() != 0.0 }.forEach { add(it.range.first, UiRule.LETTER_SPACING, it.value) }
    each(BARE_EMPTY, UiRule.BARE_EMPTY) { it.groupValues[2] }
    each(UNHEARD_ANSWER, UiRule.UNHEARD_ANSWER) { it.groupValues[1] }
    calls(code, TEXT).filter { (_, args) -> TITLE_SLOT in args && HEADING !in args }.forEach { (at, _) -> add(at, UiRule.PLAIN_TITLE, TITLE_SLOT) }
    if (file != BUTTONS) each(MATERIAL_BUTTON, UiRule.MATERIAL_BUTTON) { it.groupValues[1] }
    if (file != ROWS) {
      val menuItems = calls(code, MENU_ITEM).map { (at, args) -> at..(at + args.length) }
      SWITCH.findAll(code).filter { m -> menuItems.none { m.range.first in it } }.forEach { add(it.range.first, UiRule.BARE_SWITCH, it.value) }
    }
    // A gap named once in the file (`private val GAP = 2.dp`) is held to the scale where a call uses it,
    // the constant itself, not what is worked out from it there. A sum (`12.dp + 20.dp + 12.dp`, the
    // start of words after an icon) is held term by term, each a gap or the room of an icon.
    val named = NAMED_DP.findAll(code).associate { m -> m.groupValues[1] to DP.findAll(m.groupValues[2]).map { it.groupValues[1].toDouble() }.toList() }
    for ((at, args) in calls(code, GAP_CALLS)) {
      val values = topLevel(args)
      DP.findAll(values).filter { it.groupValues[1].toDouble() !in SCALE }.forEach { add(at + it.range.first, UiRule.SPACING, it.value) }
      for (name in NAME.findAll(values)) {
        val terms = named[name.value] ?: continue
        val allowed = if (terms.size == 1) SCALE else SCALE + ICON_SIZES
        terms.filter { it !in allowed }.forEach { add(at + name.range.first, UiRule.SPACING, "${name.value}: $it.dp") }
      }
    }
    // A Spacer that sets its size keeps the room of something else (an icon, a button), not a gap.
    for ((at, args) in calls(code, SPACER)) {
      SPACER_GAP.findAll(args).filter { it.groupValues[2].toDouble() !in SCALE }.forEach { add(at + it.range.first, UiRule.SPACING, it.value) }
    }
    val iconSizes = if (file == NOTICE) ICON_SIZES + NOTICE_ICON else ICON_SIZES
    // An icon button keeps Icon's 24 dp; a chevron anywhere else names its size, or it draws at 24 dp in a row.
    val iconButtons = calls(code, ICON_BUTTON).map { (at, args) -> at..withLambda(code, at + args.length) }
    for ((at, args) in calls(code, ICON)) {
      ICON_SIZE.findAll(args).filter { it.groupValues[1].toDouble() !in iconSizes }.forEach { add(at + it.range.first, UiRule.ICON_SIZE, it.value) }
      if (CHEVRON in args && !SIZE.containsMatchIn(args) && iconButtons.none { at in it }) add(at, UiRule.ICON_SIZE, "a chevron with no size")
    }
    return found.sortedBy { it.line }
  }

  /** For each call of one of [names], where the text between its parentheses starts, and that text. */
  private fun calls(code: String, names: Regex): List<Pair<Int, String>> =
    names.findAll(code).mapNotNull { m ->
      val open = m.range.last
      var depth = 0
      for (i in open until code.length) {
        when (code[i]) {
          '(' -> depth++
          ')' -> if (--depth == 0) return@mapNotNull open + 1 to code.substring(open + 1, i)
        }
      }
      null
    }.toList()

  /** Where the trailing lambda that follows the closing parenthesis at [close] ends, or [close] when none follows. */
  private fun withLambda(code: String, close: Int): Int {
    var i = close + 1
    while (i < code.length && code[i].isWhitespace()) i++
    if (i >= code.length || code[i] != '{') return close
    var depth = 0
    for (j in i until code.length) {
      when (code[j]) {
        '{' -> depth++
        '}' -> if (--depth == 0) return j
      }
    }
    return code.length
  }

  /** [args] with what is inside its own parentheses blanked: the values a call is given, not those of the calls inside it. */
  private fun topLevel(args: String): String {
    var depth = 0
    return buildString {
      for (c in args) {
        if (c == ')') depth--
        append(if (depth > 0) ' ' else c)
        if (c == '(') depth++
      }
    }
  }

  private fun String.lineAt(at: Int): Int = 1 + (0 until at).count { this[it] == '\n' }

  companion object {
    const val THEME = "ui/theme/"
    const val BUTTONS = "ui/components/Buttons.kt"
    const val ROWS = "ui/components/Rows.kt"
    const val NOTICE = "ui/components/Notice.kt"

    private val SCALE = setOf(0.0, 2.0, 4.0, 8.0, 12.0, 16.0, 24.0)
    private val ICON_SIZES = setOf(20.0, 24.0)

    /** "A notice's icon is 20 dp in a card, a strip or inline, on the title's first line, and 16 dp on a row, a note (its chevron too), a part of a partial result or a gray `ReadFailed`." */
    private const val NOTICE_ICON = 16.0

    private val HEX_COLOR = Regex("""\bColor\(\s*(0x|[0-9]|red\s*=)""")
    private val NAMED_COLOR = Regex("""\bColor\.(Black|White|Red|Green|Blue|Gray|Grey|DarkGray|LightGray|Yellow|Cyan|Magenta)\b""")
    private val FILL = Regex("""\b(errorContainer|healthFailContainer)\b""")
    private val FONT_SIZE = Regex("""\bfontSize\s*=(?!=)""")
    private val SP = Regex("""(?<![\w.])(?<!letterSpacing\s{0,4}=\s{0,4}[-(]{0,2})\d+(\.\d+)?\.sp\b""")
    private val FONT_WEIGHT = Regex("""\bfontWeight\s*=(?!=)|\bFontWeight\.\w+""")
    private val FONT_FAMILY = Regex("""\bFontFamily\.\w+|\b(Inter|InterDisplay)\b""")
    private val RADIUS = Regex("""\b(RoundedCornerShape|AbsoluteRoundedCornerShape|CutCornerShape)\(|\bCircleShape\b""")
    private val NEVER = Regex("""\bBrush\.\w*[Gg]radient\b|\.(shadow|blur)\(|\b(shadowElevation|tonalElevation)\s*=\s*(?!0\.dp)""")
    private val LETTER_SPACING = Regex("""\bletterSpacing\s*=\s*\(?-?(\d+(?:\.\d+)?)\)?\.(?:sp|em)\b""")
    private val MATERIAL_BUTTON = Regex("""\bandroidx\.compose\.material3\.(Button|FilledTonalButton|OutlinedButton|TextButton|ElevatedButton)\b""")
    private val SWITCH = Regex("""\bSwitch\(""")

    /**
     * An empty state named as one (`*_none`, `*_empty`, and those with one more word, such as
     * `*_none_match`) put in words by a plain text: it is an `EmptyNote`. Not seen: a sentence
     * handed on in a variable, a condition or a page model, and names that say "no" otherwise
     * (`machine_no_disks`), which most messages share.
     */
    private val BARE_EMPTY = Regex("""\b(Text|Note)\(\s*(?:text\s*=\s*)?(?:pluralStringResource|stringResource)\(\s*R\.(?:string|plurals)\.([a-z0-9_]*?_(?:none|empty)(?:_[a-z]+)?)\b""")
    private val TEXT = Regex("""\bText\(""")
    private const val TITLE_SLOT = "typography.headlineSmall"
    private const val HEADING = "heading()"

    /** What was asked and failed, put in a plain text. Not seen: a failure under another name, or read off a state. */
    private val UNHEARD_ANSWER = Regex("""\b(\w*(?:[eE]rror|refused|failure))\?\.let\s*\{\s*(?:Selectable\s*\{\s*)?Text\(""")
    private val MENU_ITEM = Regex("""\bDropdownMenuItem\(""")
    private val GAP_CALLS = Regex("""\b(padding|PaddingValues|spacedBy)\(""")
    private val SPACER = Regex("""\bSpacer\(""")
    private val SPACER_GAP = Regex("""\b(width|height)\(\s*(\d+(?:\.\d+)?)\.dp\s*\)""")
    private val ICON = Regex("""\bIcon\(""")
    private val ICON_BUTTON = Regex("""\b\w*Icon(?:Toggle)?Button\(""")
    private const val CHEVRON = "R.drawable.ic_chevron"
    private val SIZE = Regex("""\bsize\(""")
    /** A constant of dp written as one value or a sum of values, alone on its line. */
    private val NAMED_DP = Regex("""\bval\s+([A-Z][A-Z0-9_]*)\s*=\s*(\d+(?:\.\d+)?\.dp(?:\s*\+\s*\d+(?:\.\d+)?\.dp)*)\s*$""", RegexOption.MULTILINE)
    private val NAME = Regex("""\b[A-Z][A-Z0-9_]*\b""")
    private val DP = Regex("""(?<![\w.])(\d+(?:\.\d+)?)\.dp\b""")
    private val ICON_SIZE = Regex("""\bsize\(\s*(\d+(?:\.\d+)?)\.dp\s*\)""")

    /** [text] with its comments and the insides of its strings and characters turned to spaces, its lines kept. */
    fun codeOf(text: String): String {
      val out = StringBuilder(text.length)
      var i = 0
      fun blank(until: Int) {
        while (i < until) {
          out.append(if (text[i] == '\n') '\n' else ' ')
          i++
        }
      }
      while (i < text.length) {
        when {
          text.startsWith("//", i) -> blank(text.indexOf('\n', i).let { if (it < 0) text.length else it })
          text.startsWith("/*", i) -> {
            var depth = 0
            var j = i
            while (j < text.length) {
              if (text.startsWith("/*", j)) {
                depth++
                j += 2
              } else if (text.startsWith("*/", j)) {
                j += 2
                if (--depth == 0) break
              } else {
                j++
              }
            }
            blank(j)
          }
          text.startsWith("\"\"\"", i) -> {
            out.append("\"\"\"")
            i += 3
            val end = text.indexOf("\"\"\"", i).let { if (it < 0) text.length else it }
            blank(end)
            if (i < text.length) {
              out.append("\"\"\"")
              i += 3
            }
          }
          text[i] == '"' || text[i] == '\'' -> {
            val quote = text[i]
            out.append(quote)
            i++
            var j = i
            while (j < text.length && text[j] != quote && text[j] != '\n') j += if (text[j] == '\\') 2 else 1
            blank(minOf(j, text.length))
            if (i < text.length && text[i] == quote) {
              out.append(quote)
              i++
            }
          }
          else -> out.append(text[i++])
        }
      }
      return out.toString()
    }
  }
}

class UiGuardTest {
  /** A break of a rule kept on purpose: in [file], for [rule], on lines that hold [on], [count] of them, no more. */
  private data class Kept(val file: String, val rule: UiRule, val on: String, val why: String, val count: Int = 1)

  private companion object {
    /** What the page allows in its own words, or what its rules do not reach. */
    val ALLOWED =
      listOf(
        Kept("ui/components/Checked.kt", UiRule.NEVER, "Brush.linearGradient", "\"the sheen of a skeleton behind what is being read again\" (Never)."),
        Kept("ui/objects/ConfirmWrite.kt", UiRule.FILL, "errorContainer", "\"`healthOkContainer` and `errorContainer` mark the added and the removed lines in the diff of a change\" (Color)."),
        Kept("ui/logs/LogPane.kt", UiRule.FONT_WEIGHT, "if (s.bold) FontWeight.SemiBold", "\"Bold is the semibold cut\" of a log's colors (Color).", count = 2),
        Kept("ui/logs/LogLines.kt", UiRule.FONT_WEIGHT, "LevelTone.ERROR -> SpanStyle(color = p.healthFail, fontWeight = FontWeight.SemiBold)", "\"an error red in the semibold cut\" (Color, the level words of a log).", count = 2),
        Kept("ui/objects/YamlEditor.kt", UiRule.FILL, "errorContainer", "\"What is wrong with the text shows in one line above the row\": the editor's banner, and the line it names.", count = 2),
        Kept("ui/shell/TerminalKeysRow.kt", UiRule.FONT_SIZE, "HINT_SHARE", "\"a key of the terminal's row shows its second meaning at three quarters of its label's slot\" (Type)."),
        Kept("ui/objects/ObjectScreen.kt", UiRule.FONT_SIZE, "maxFontSize = value.fontSize", "\"a tile shrinks a value that does not fit\" (Type); it starts from its slot."),
        Kept("LookoutApp.kt", UiRule.FONT_SIZE, "minFontSize", "\"a tab of the navigation bar shrinks its label to stay on one line\" (Type); it starts from its slot."),
        Kept("navigation/LargeScreenShell.kt", UiRule.FONT_SIZE, "RAIL_NAME_LEAST", "The cluster on the rail is \"smaller down to 11 sp, then cut in its middle\" (Large screens)."),
        Kept("ui/intake/ScanScreen.kt", UiRule.THEME_COLOR, "Color.", "The boxes of the codes lie on the camera's picture, which no theme token knows.", count = 3),
        Kept("ui/lock/LockScreen.kt", UiRule.RADIUS, "CircleShape", "The launcher icon is clipped as a launcher clips it: the mark, not a control or a container.", count = 2),
        Kept("ui/forward/ForwardSheet.kt", UiRule.BARE_EMPTY, "forward_browser_none", "The label of a chip that picks no scheme, not an empty list."),
        Kept("ui/settings/TalosScreen.kt", UiRule.BARE_EMPTY, "R.string.talos_none", "The title of a choice (no Talos) and what it means, not an empty list.", count = 2),
        Kept("ui/objects/DrainSheet.kt", UiRule.BARE_EMPTY, "drain_pod_empty_dir", "What a pod loses on its emptyDir volumes, not an empty list."),
        Kept("ui/events/EventsScreen.kt", UiRule.BARE_EMPTY, "events_facet_none", "The facet panel is a card: \"A chart with nothing to draw keeps its line in its card, where a note would draw a box in a card\", and so does the panel."),
        Kept("ui/integrations/CephScreen.kt", UiRule.BARE_EMPTY, "ceph_tools_none", "What to deploy to run Ceph's commands from here, under the checks, not an empty list."),
        Kept("ui/objects/ObjectPage.kt", UiRule.PLAIN_TITLE, "model.headline?.let", "What the object is up to, in the slot of a title: the page's own title stands over it."),
        Kept("ui/machines/MachineScreen.kt", UiRule.PLAIN_TITLE, "headline?.let", "The same line on a machine's page."),
        Kept("ui/objects/ConfirmWrite.kt", UiRule.BARE_EMPTY, "write_diff_none", "What a dry run answered, in the diff's place: the answer of a write keeps its own line."),
      )

    /**
     * Breaks in files that open work is changing now. Each one is cleared, fixed or moved to
     * [ALLOWED], once that work is merged.
     */
    val PENDING = listOf<Kept>()
  }

  private fun found(body: String, file: String = "ui/Sample.kt"): List<String> = UiScan(mapOf(file to body)).findings().map { "${it.line} ${it.rule} ${it.what}" }

  @Test
  fun aBreakIsFound() {
    assertEquals(listOf("1 THEME_COLOR Color(0x"), found("val c = Color(0xFF00FF00)"))
    assertEquals(listOf("1 THEME_COLOR Color.White"), found("Text(\"a\", color = Color.White)"))
    assertEquals(listOf("1 FILL errorContainer"), found("Surface(color = MaterialTheme.colorScheme.errorContainer) {}"))
    assertEquals(listOf("1 FONT_SIZE fontSize =", "1 FONT_SIZE 9.sp"), found("Text(\"a\", style = s.copy(fontSize = 9.sp))"))
    assertEquals(listOf("1 FONT_WEIGHT fontWeight =", "1 FONT_WEIGHT FontWeight.SemiBold"), found("Text(\"a\", fontWeight = FontWeight.SemiBold)"))
    assertEquals(listOf("1 FONT_FAMILY FontFamily.Serif"), found("Text(\"a\", fontFamily = FontFamily.Serif)"))
    assertEquals(listOf("1 SPACING 6.dp"), found("Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {}"))
    assertEquals(listOf("1 SPACING 3.dp"), found("Box(Modifier.padding(start = 16.dp, top = 3.dp))"))
    assertEquals(listOf("2 SPACING width(10.dp)"), found("Column {\n  Spacer(Modifier.width(10.dp))\n}"))
    assertEquals(listOf("3 SPACING 6.dp"), found("Row(\n  Modifier.padding(\n    top = 6.dp,\n  ),\n) {}"))
    assertEquals(listOf("2 SPACING KEY_GAP: 1.0.dp"), found("private val KEY_GAP = 1.dp\nBox(Modifier.padding(horizontal = KEY_GAP))"))
    assertEquals(listOf("2 SPACING WORDS: 18.0.dp"), found("private val WORDS = 12.dp + 18.dp + 12.dp\nBox(Modifier.padding(start = WORDS))"))
    assertEquals(listOf("1 SPACING height(32.dp)"), found("Spacer(Modifier.height(32.dp))"))
    assertEquals(listOf("1 SPACING 32.dp"), found("LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 32.dp)) {}"))
    assertEquals(listOf("1 RADIUS RoundedCornerShape(", "1 RADIUS CircleShape"), found("val a = RoundedCornerShape(4.dp); val b = CircleShape"))
    assertEquals(listOf("1 MATERIAL_BUTTON TextButton"), found("import androidx.compose.material3.TextButton"))
    assertEquals(listOf("1 BARE_SWITCH Switch("), found("Row { Text(label); Switch(checked = on, onCheckedChange = null) }"))
    assertEquals(listOf("1 ICON_SIZE size(18.dp)"), found("Icon(painterResource(R.drawable.ic_chevron), null, modifier = Modifier.size(18.dp).rotate(90f))"))
    assertEquals(listOf("1 ICON_SIZE size(16.dp)"), found("Icon(painterResource(R.drawable.ic_chevron), null, modifier = Modifier.size(16.dp))"))
    assertEquals(listOf("1 ICON_SIZE a chevron with no size"), found("Icon(painterResource(R.drawable.ic_chevron), null, tint = c)"))
    assertEquals(listOf("1 NEVER .shadow("), found("Box(Modifier.shadow(4.dp))"))
    assertEquals(listOf("1 LETTER_SPACING letterSpacing = 0.1.em"), found("val s = labelSmall.copy(letterSpacing = 0.1.em)"))
    assertEquals(listOf("1 LETTER_SPACING letterSpacing = -0.5.sp"), found("val s = labelSmall.copy(letterSpacing = -0.5.sp)"))
    assertEquals(listOf("1 PLAIN_TITLE typography.headlineSmall"), found("Text(title, style = MaterialTheme.typography.headlineSmall)"))
    assertEquals(listOf("1 UNHEARD_ANSWER error"), found("error?.let { Selectable { Text(it, color = MaterialTheme.colorScheme.error) } }"))
    assertEquals(listOf("1 UNHEARD_ANSWER unlockError"), found("unlockError?.let { Text(it) }"))
    assertEquals(listOf("1 BARE_EMPTY events_none"), found("if (events.isEmpty()) item { Text(stringResource(R.string.events_none), color = quiet) }"))
    assertEquals(listOf("1 BARE_EMPTY logs_none_match"), found("Text(stringResource(R.string.logs_none_match))"))
    assertEquals(listOf("1 BARE_EMPTY files_empty"), found("item { Note(stringResource(R.string.files_empty)) }"))
    assertEquals(listOf("1 BARE_EMPTY events_none_warning"), found("Text(text = stringResource(R.string.events_none_warning))"))
  }

  @Test
  fun whatFollowsTheRulesIsNot() {
    assertEquals(emptyList<String>(), found("Text(\"a\", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)"))
    assertEquals(emptyList<String>(), found("Row(Modifier.padding(horizontal = 16.dp, vertical = 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {}"))
    assertEquals(emptyList<String>(), found("Box(Modifier.size(32.dp).heightIn(min = 48.dp).border(1.dp, c, Corners.inset))"))
    assertEquals(emptyList<String>(), found("Icon(painterResource(R.drawable.ic_check), null, modifier = Modifier.size(20.dp))"))
    assertEquals(emptyList<String>(), found("import androidx.compose.material3.ButtonDefaults\nimport androidx.compose.material3.IconButton"))
    assertEquals(emptyList<String>(), found("SwitchRow(title, checked = on) {}"))
    assertEquals(emptyList<String>(), found("IconButton(onClick = next) { Icon(painterResource(R.drawable.ic_chevron), contentDescription = name) }"))
    assertEquals(emptyList<String>(), found("FilledIconButton(onClick = next, content = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = name) })"))
    assertEquals(emptyList<String>(), found("Icon(\n  painterResource(R.drawable.ic_chevron),\n  contentDescription = null,\n  modifier = Modifier.size(20.dp),\n)"))
    assertEquals(emptyList<String>(), found("BasicText(t, autoSize = TextAutoSize.StepBased(maxFontSize = value.fontSize))"))
    // A letter spacing of nothing is no size and no eyebrow.
    assertEquals(emptyList<String>(), found("val s = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)"))
    // The room of an icon, and the values of a call inside a padding, are not gaps.
    assertEquals(emptyList<String>(), found("leadingIcon = { if (on) Icon(check, null, modifier = Modifier.size(20.dp)) else Spacer(Modifier.size(20.dp)) }"))
    assertEquals(emptyList<String>(), found("Spacer(Modifier.size(40.dp))"))
    assertEquals(emptyList<String>(), found("private val KEY_GAP = 2.dp\nBox(Modifier.padding(horizontal = KEY_GAP / 2))"))
    assertEquals(emptyList<String>(), found("private val WORDS = 12.dp + 20.dp + 12.dp\nBox(Modifier.padding(start = WORDS))"))
    assertEquals(emptyList<String>(), found("Box(Modifier.padding(top = ((line - 10.dp) / 2).coerceAtLeast(0.dp)))"))
    // "A setting inside a menu is a `DropdownMenuItem` with the `Switch` at its end."
    assertEquals(emptyList<String>(), found("DropdownMenuItem(\n  text = { Text(label) },\n  trailingIcon = { Switch(checked = on, onCheckedChange = null) },\n  onClick = flip,\n)"))
    assertEquals(emptyList<String>(), found("SheetTitle(title)\nText(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })"))
    assertEquals(emptyList<String>(), found("error?.let { AnswerError(it) }\nsupportingText = error?.let { { Text(it) } }"))
    // An empty state as a note, and names that only hold the words.
    assertEquals(emptyList<String>(), found("EmptyNote(stringResource(R.string.events_none))"))
    assertEquals(emptyList<String>(), found("Text(stringResource(R.string.events_nothing))\nText(stringResource(R.string.empty_hint))"))
    // A note's icon and its chevron are 16 dp.
    assertEquals(emptyList<String>(), found("Icon(painterResource(R.drawable.ic_chevron), null, modifier = Modifier.size(16.dp))", file = UiScan.NOTICE))
  }

  @Test
  fun commentsStringsAndTheThemeAreNotRead() {
    assertEquals(emptyList<String>(), found("// Color(0xFF000000) and 9.sp\n/* padding(3.dp) /* nested */ CircleShape */\nval s = \"Color.White 6.dp\"\nval r = \"\"\"\n fontSize = 9.sp\n\"\"\""))
    assertEquals(emptyList<String>(), found("val c = Color(0xFF00FF00)", file = "ui/theme/Color.kt"))
    assertEquals(emptyList<String>(), found("Switch(checked = on, onCheckedChange = null)", file = UiScan.ROWS))
    assertEquals(listOf("3 SPACING 6.dp"), found("val q = '\"'\n// padding(6.dp)\nBox(Modifier.padding(6.dp))"))
  }

  @Test
  fun everyRuleQuotesThePage() {
    val page = listOf("../docs/ui.md", "docs/ui.md").map(::File).first { it.exists() }.readText()
    // A sentence wraps on the page and continues in a list item: one space for every run of blanks.
    val words = page.replace(Regex("""\s+"""), " ")
    val rules = UiRule.entries.filter { it.quote !in words }
    assertTrue("These rules no longer quote docs/ui.md; follow the page:\n" + rules.joinToString("\n") { "${it.name}: ${it.quote}" }, rules.isEmpty())
    val reasons = ALLOWED.flatMap { k -> Regex("\"([^\"]+)\"").findAll(k.why).map { it.groupValues[1] }.filter { it !in words }.map { "${k.file}: $it" } }
    assertTrue("These exceptions quote what docs/ui.md no longer says:\n" + reasons.joinToString("\n"), reasons.isEmpty())
  }

  @Test
  fun noScreenBreaksARule() {
    val sources = MainSources.kotlin.mapKeys { it.key.removePrefix("casa/nerds/lookout/") }
    assertTrue("No Kotlin source found", sources.size > 100)
    val lines = sources.mapValues { it.value.lines() }
    val all = UiScan(sources).findings()
    val kept = ALLOWED + PENDING
    fun keptBy(f: UiFinding) = kept.firstOrNull { it.file == f.file && it.rule == f.rule && lines.getValue(f.file)[f.line - 1].contains(it.on) }
    val broken = all.filter { keptBy(it) == null }
    assertTrue("These break the rules of docs/ui.md. Follow the rule, or list the break in ALLOWED or PENDING with its reason:\n" + broken.joinToString("\n"), broken.isEmpty())
    val covered = all.groupingBy { keptBy(it) }.eachCount()
    val off = kept.filter { covered[it] != it.count }.map { "$it covers ${covered[it] ?: 0}" }
    assertTrue("These exceptions do not cover the number of breaks they say; fix the count or remove them:\n" + off.joinToString("\n"), off.isEmpty())
  }
}
