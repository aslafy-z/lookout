package casa.nerds.lookout.ui

import casa.nerds.lookout.text.MainSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A rule of `docs/ui.md` that can be read off the sources, in the words of its section. */
enum class UiRule(val says: String) {
  THEME_COLOR("Color: a screen takes colors from the theme tokens only"),
  FILL("Color, rule 7: errorContainer is for what Now puts first, a banner and the pill of a broken state"),
  TINT("Color, rule 7: a state tint is for a status pill, a card that reports a problem and an error line of a log"),
  GREEN("Color, rule 4: green words are for what a write answered and the INFO of a log"),
  FONT_SIZE("Type: a screen names a slot and never a size"),
  FONT_WEIGHT("Type: a screen names a slot and never a weight"),
  FONT_FAMILY("Type: a screen never names a family other than Mono"),
  SPACING("Spacing: one scale, in dp: 2, 4, 8, 12, 16, 24"),
  RADIUS("Corners: a screen names the role and never a radius"),
  MATERIAL_BUTTON("Corners: buttons come from ui/components/Buttons.kt, a screen never imports Material's own"),
  BARE_SWITCH("Switch rows: a screen never puts a Switch next to a label itself"),
  ICON_SIZE("Icons: 24 dp in a header and the navigation bar, 20 dp inside a row, a chip or a button"),
  NEVER("Never: gradients, shadows, blur, glow"),
}

data class UiFinding(val file: String, val line: Int, val rule: UiRule, val what: String) {
  override fun toString() = "$file:$line: $what (${rule.says})"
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
    each(TINT, UiRule.TINT)
    each(GREEN, UiRule.GREEN)
    each(FONT_SIZE, UiRule.FONT_SIZE)
    each(SP, UiRule.FONT_SIZE)
    each(FONT_WEIGHT, UiRule.FONT_WEIGHT)
    each(FONT_FAMILY, UiRule.FONT_FAMILY)
    each(RADIUS, UiRule.RADIUS)
    each(NEVER, UiRule.NEVER)
    if (file != BUTTONS) each(MATERIAL_BUTTON, UiRule.MATERIAL_BUTTON) { it.groupValues[1] }
    if (file != ROWS) each(SWITCH, UiRule.BARE_SWITCH)
    for ((start, args) in calls(code, SPACING_CALLS)) {
      DP.findAll(args).filter { it.groupValues[1].toDouble() !in SCALE }.forEach { add(start, UiRule.SPACING, it.value) }
    }
    for ((start, args) in calls(code, ICON)) {
      ICON_SIZE.findAll(args).filter { it.groupValues[1].toDouble() !in ICON_SIZES }.forEach { add(start, UiRule.ICON_SIZE, it.value) }
    }
    return found.sortedBy { it.line }
  }

  /** Where each call of one of [names] starts, with the text between its parentheses. */
  private fun calls(code: String, names: Regex): List<Pair<Int, String>> =
    names.findAll(code).mapNotNull { m ->
      val open = m.range.last
      var depth = 0
      for (i in open until code.length) {
        when (code[i]) {
          '(' -> depth++
          ')' -> if (--depth == 0) return@mapNotNull m.range.first to code.substring(open + 1, i)
        }
      }
      null
    }.toList()

  private fun String.lineAt(at: Int): Int = 1 + (0 until at).count { this[it] == '\n' }

  companion object {
    const val THEME = "ui/theme/"
    const val BUTTONS = "ui/components/Buttons.kt"
    const val ROWS = "ui/components/Rows.kt"

    private val SCALE = setOf(0.0, 2.0, 4.0, 8.0, 12.0, 16.0, 24.0)
    private val ICON_SIZES = setOf(20.0, 24.0)

    private val HEX_COLOR = Regex("""\bColor\(\s*(0x|[0-9]|red\s*=)""")
    private val NAMED_COLOR = Regex("""\bColor\.(Black|White|Red|Green|Blue|Gray|Grey|DarkGray|LightGray|Yellow|Cyan|Magenta)\b""")
    private val FILL = Regex("""\b(errorContainer|healthFailContainer)\b""")
    private val TINT = Regex("""\b(healthOkContainer|healthWarnContainer|healthWarnSoft|healthFailSoft)\b""")
    private val GREEN = Regex("""\bhealthOk\b""")
    private val FONT_SIZE = Regex("""\bfontSize\s*=(?!=)""")
    private val SP = Regex("""(?<![\w.])\d+(\.\d+)?\.sp\b""")
    private val FONT_WEIGHT = Regex("""\bfontWeight\s*=(?!=)|\bFontWeight\.\w+""")
    private val FONT_FAMILY = Regex("""\bFontFamily\.\w+|\b(Inter|InterDisplay)\b""")
    private val RADIUS = Regex("""\b(RoundedCornerShape|AbsoluteRoundedCornerShape|CutCornerShape)\(|\bCircleShape\b""")
    private val NEVER = Regex("""\bBrush\.\w*[Gg]radient\b|\.(shadow|blur)\(|\b(shadowElevation|tonalElevation)\s*=\s*(?!0\.dp)""")
    private val MATERIAL_BUTTON = Regex("""\bandroidx\.compose\.material3\.(Button|FilledTonalButton|OutlinedButton|TextButton|ElevatedButton)\b(?!Defaults|Colors)""")
    private val SWITCH = Regex("""\bSwitch\(""")
    private val SPACING_CALLS = Regex("""\b(padding|PaddingValues|spacedBy|Spacer)\(""")
    private val ICON = Regex("""\bIcon\(""")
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
  /** A break of a rule kept on purpose: in [file], for [rule], on a line that holds [on]. */
  private data class Kept(val file: String, val rule: UiRule, val on: String, val why: String)

  private companion object {
    val KEPT =
      listOf(
        Kept("ui/now/NowScreen.kt", UiRule.FILL, "errorContainer", "The failing card is what Now puts first."),
        Kept("ui/components/Load.kt", UiRule.FILL, "errorContainer", "RefreshProblem is the banner of a refresh that failed."),
        Kept("ui/objects/ConfirmWrite.kt", UiRule.FILL, "errorContainer", "The removed lines of a diff (Color, not colors of the interface)."),
        Kept("ui/objects/ConfirmWrite.kt", UiRule.TINT, "healthOkContainer", "The added lines of a diff (Color, not colors of the interface)."),
        Kept("ui/components/Common.kt", UiRule.FILL, "errorContainer", "StatusPill: the pill of a broken state."),
        Kept("ui/components/Common.kt", UiRule.TINT, "healthOkContainer", "StatusPill: the pill of a state that is as expected."),
        Kept("ui/components/Common.kt", UiRule.TINT, "healthWarnContainer", "StatusPill: the pill of a state that needs a look."),
        Kept("ui/integrations/ArgoAppContent.kt", UiRule.TINT, "healthFailSoft", "A condition of an Argo CD app is a card that reports a problem."),
        Kept("ui/logs/LogPane.kt", UiRule.TINT, "healthFailSoft", "The band of an error line of a log."),
        Kept("ui/logs/LogPane.kt", UiRule.GREEN, "healthOk", "The INFO of a log."),
        Kept("ui/objects/YamlEditor.kt", UiRule.FILL, "errorContainer", "What is wrong with the text is the editor's banner, and the line it names is marked with it."),
        Kept("ui/components/ActionBar.kt", UiRule.GREEN, "healthOk", "The notice above the action bar says what a write answered."),
        Kept("ui/machines/TalosOpSheet.kt", UiRule.GREEN, "healthOk", "The result in a sheet says what a write answered."),
        Kept("ui/shell/TermlibTerminal.kt", UiRule.GREEN, "healthOk", "The terminal has the sixteen colors a shell expects."),
        Kept("ui/objects/YamlEditor.kt", UiRule.FONT_SIZE, ".sp", "The YAML editor sets its own size (Type)."),
        Kept("ui/objects/ObjectScreen.kt", UiRule.FONT_SIZE, "minFontSize", "A tile shrinks what does not fit (Type); it starts from its slot."),
        Kept("LookoutApp.kt", UiRule.FONT_SIZE, ".sp", "A tab label shrinks rather than wraps at a large font scale (Type); it starts from its slot."),
        Kept("ui/logs/LogPane.kt", UiRule.SPACING, "72.dp", "Room under the newest line for Follow, which floats over it: a 56 dp button and its 16 dp margin."),
        Kept("ui/intake/ScanScreen.kt", UiRule.THEME_COLOR, "Color.", "The boxes of the codes lie on the camera's picture, which no theme token knows."),
        Kept("ui/lock/LockScreen.kt", UiRule.RADIUS, "CircleShape", "The launcher icon is clipped as a launcher clips it; it is the mark, not a control or a container."),
      )
  }

  private fun found(body: String, file: String = "ui/Sample.kt"): List<String> = UiScan(mapOf(file to body)).findings().map { "${it.line} ${it.rule} ${it.what}" }

  @Test
  fun aBreakIsFound() {
    assertEquals(listOf("1 THEME_COLOR Color(0x"), found("val c = Color(0xFF00FF00)"))
    assertEquals(listOf("1 THEME_COLOR Color.White"), found("Text(\"a\", color = Color.White)"))
    assertEquals(listOf("1 FILL errorContainer"), found("Surface(color = MaterialTheme.colorScheme.errorContainer) {}"))
    assertEquals(listOf("1 GREEN healthOk"), found("Text(\"a\", color = LookoutTheme.colors.healthOk)"))
    assertEquals(listOf("1 TINT healthWarnSoft"), found("Surface(color = LookoutTheme.colors.healthWarnSoft) {}"))
    assertEquals(listOf("1 TINT healthOkContainer"), found("Box(Modifier.background(LookoutTheme.colors.healthOkContainer))"))
    assertEquals(listOf("1 FONT_SIZE fontSize =", "1 FONT_SIZE 9.sp"), found("Text(\"a\", style = s.copy(fontSize = 9.sp))"))
    assertEquals(listOf("1 FONT_WEIGHT fontWeight =", "1 FONT_WEIGHT FontWeight.SemiBold"), found("Text(\"a\", fontWeight = FontWeight.SemiBold)"))
    assertEquals(listOf("1 FONT_FAMILY FontFamily.Serif"), found("Text(\"a\", fontFamily = FontFamily.Serif)"))
    assertEquals(listOf("1 SPACING 6.dp"), found("Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {}"))
    assertEquals(listOf("1 SPACING 3.dp"), found("Box(Modifier.padding(start = 16.dp, top = 3.dp))"))
    assertEquals(listOf("2 SPACING 10.dp"), found("Column {\n  Spacer(Modifier.width(10.dp))\n}"))
    assertEquals(listOf("1 SPACING 32.dp"), found("LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 32.dp)) {}"))
    assertEquals(listOf("1 RADIUS RoundedCornerShape(", "1 RADIUS CircleShape"), found("val a = RoundedCornerShape(4.dp); val b = CircleShape"))
    assertEquals(listOf("1 MATERIAL_BUTTON TextButton"), found("import androidx.compose.material3.TextButton"))
    assertEquals(listOf("1 BARE_SWITCH Switch("), found("Switch(checked = on, onCheckedChange = null)"))
    assertEquals(listOf("1 ICON_SIZE size(18.dp)"), found("Icon(painterResource(R.drawable.ic_chevron), null, modifier = Modifier.size(18.dp).rotate(90f))"))
    assertEquals(listOf("1 NEVER .shadow("), found("Box(Modifier.shadow(4.dp))"))
  }

  @Test
  fun whatFollowsTheRulesIsNot() {
    assertEquals(emptyList<String>(), found("Text(\"a\", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)"))
    assertEquals(emptyList<String>(), found("Row(Modifier.padding(horizontal = 16.dp, vertical = 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {}"))
    assertEquals(emptyList<String>(), found("Box(Modifier.size(32.dp).heightIn(min = 48.dp).border(1.dp, c, Corners.inset))"))
    assertEquals(emptyList<String>(), found("Icon(painterResource(R.drawable.ic_check), null, modifier = Modifier.size(20.dp))"))
    assertEquals(emptyList<String>(), found("import androidx.compose.material3.ButtonDefaults\nimport androidx.compose.material3.IconButton"))
    assertEquals(emptyList<String>(), found("SwitchRow(title, checked = on) {}"))
    assertEquals(emptyList<String>(), found("BasicText(t, autoSize = TextAutoSize.StepBased(maxFontSize = value.fontSize))"))
  }

  @Test
  fun commentsStringsAndTheThemeAreNotRead() {
    assertEquals(emptyList<String>(), found("// Color(0xFF000000) and 9.sp\n/* padding(3.dp) /* nested */ CircleShape */\nval s = \"Color.White 6.dp\"\nval r = \"\"\"\n fontSize = 9.sp\n\"\"\""))
    assertEquals(emptyList<String>(), found("val c = Color(0xFF00FF00)", file = "ui/theme/Color.kt"))
    assertEquals(emptyList<String>(), found("Switch(checked = on, onCheckedChange = null)", file = UiScan.ROWS))
    assertEquals(listOf("3 SPACING 6.dp"), found("val q = '\"'\n// padding(6.dp)\nBox(Modifier.padding(6.dp))"))
  }

  @Test
  fun noScreenBreaksARule() {
    val sources = MainSources.kotlin.mapKeys { it.key.removePrefix("casa/nerds/lookout/") }
    assertTrue("No Kotlin source found", sources.size > 100)
    val lines = sources.mapValues { it.value.lines() }
    val all = UiScan(sources).findings()
    fun keptBy(f: UiFinding) = KEPT.firstOrNull { it.file == f.file && it.rule == f.rule && lines.getValue(f.file)[f.line - 1].contains(it.on) }
    val broken = all.filter { keptBy(it) == null }
    assertTrue("These break the rules of docs/ui.md. Follow the rule, or keep the break in KEPT with its reason:\n" + broken.joinToString("\n"), broken.isEmpty())
    val unused = KEPT.filter { k -> all.none { keptBy(it) == k } }
    assertTrue("These exceptions no longer match a line, remove them:\n" + unused.joinToString("\n"), unused.isEmpty())
  }
}
