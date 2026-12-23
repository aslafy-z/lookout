package casa.nerds.lookout.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import casa.nerds.lookout.store.ClusterColor
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.glyphColor
import casa.nerds.lookout.ui.components.pillColors
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
  private fun channel(c: Float): Double = if (c <= 0.04045f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

  private fun luminance(c: Color): Double = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)

  /** The WCAG 2 contrast ratio of two opaque colors, from 1 to 21. */
  private fun ratio(a: Color, b: Color): Double {
    val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
    return (hi + 0.05) / (lo + 0.05)
  }

  private fun check(theme: String, what: String, fg: Color, bg: Color, min: Double) {
    val r = ratio(fg, bg)
    assertTrue("$theme: $what is %.2f, under $min".format(r), r >= min)
  }

  private fun check(theme: String, s: ColorScheme, c: LookoutColors) {
    val texts =
      mapOf(
        "onSurface" to s.onSurface,
        "onSurfaceVariant" to s.onSurfaceVariant,
        "textTertiary" to c.textTertiary,
        "primary" to s.primary,
        "machine" to c.machine,
        "healthOk" to c.healthOk,
        "healthWarn" to c.healthWarn,
        "healthFail" to c.healthFail,
        "healthPending" to c.healthPending,
      ) + c.series.mapIndexed { i, color -> "series $i" to color }
    val surfaces =
      mapOf(
        "background" to s.background,
        "surfaceContainerHighest" to s.surfaceContainerHighest,
        "surfaceContainerLowest" to s.surfaceContainerLowest,
        "errorContainer" to s.errorContainer,
      )
    for ((surface, bg) in surfaces) for ((text, fg) in texts) check(theme, "$text on $surface", fg, bg, TEXT)

    // Only the two text colors stand on the sheen of a skeleton: what waits has no other.
    for ((text, fg) in mapOf("onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant)) check(theme, "$text on the sheen of a skeleton", fg, c.sheen, TEXT)

    // Each pill's label and glyph on its fill, as StatusPill draws them.
    for (health in Health.entries + null) {
      val (bg, fg) = pillColors(health, s, c)
      check(theme, "${health ?: "setting"} pill label", fg, bg, TEXT)
      if (health != null) check(theme, "$health glyph on its pill", health.glyphColor(c), bg, GLYPH)
    }
    check(theme, "added line of a diff", c.onHealthOkContainer, c.healthOkContainer, TEXT)
    // A cluster color: the status bar's clock on it, and the fill as a 3 dp line on the page.
    assertEquals("one fill per cluster color", ClusterColor.entries.size, c.clusterFills.size)
    for (color in ClusterColor.entries) {
      check(theme, "status bar text on $color", c.onClusterFill, c.fill(color), TEXT)
      check(theme, "$color line on the page", c.fill(color), s.background, GLYPH)
      check(theme, "$color line on the navigation bar", c.fill(color), s.surfaceContainer, GLYPH)
    }
    check(theme, "onPrimary on primary", s.onPrimary, s.primary, TEXT)
    check(theme, "onPrimaryContainer on primaryContainer", s.onPrimaryContainer, s.primaryContainer, TEXT)
    check(theme, "onError on error", s.onError, s.error, TEXT)
    // A snackbar: its words and its action on the inverse surface.
    check(theme, "inverseOnSurface on inverseSurface", s.inverseOnSurface, s.inverseSurface, TEXT)
    check(theme, "inversePrimary on inverseSurface", s.inversePrimary, s.inverseSurface, TEXT)
    // What a failing workload's row writes, while its page shows beside the list.
    for ((text, fg) in mapOf("onSurfaceVariant" to s.onSurfaceVariant, "primary" to s.primary)) check(theme, "$text on a marked row", fg, s.primaryContainer, TEXT)
    // The colors of YAML, on the fill that marks what a search found in it.
    for ((text, fg) in mapOf("onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant)) {
      check(theme, "$text on a found mark", fg, s.primaryContainer, TEXT)
    }

    // Glyphs sit on the page and on every container level a card or row uses.
    val under =
      mapOf(
        "background" to s.background,
        "surfaceContainerLow" to s.surfaceContainerLow,
        "surfaceContainer" to s.surfaceContainer,
        "surfaceContainerHigh" to s.surfaceContainerHigh,
        "surfaceContainerHighest" to s.surfaceContainerHighest,
      )
    for ((surface, bg) in under) {
      check(theme, "OK glyph on $surface", c.glyphOk, bg, GLYPH)
      check(theme, "WARN glyph on $surface", c.glyphWarn, bg, GLYPH)
      check(theme, "FAIL glyph on $surface", c.glyphFail, bg, GLYPH)
      check(theme, "PENDING ring on $surface", c.healthPending, bg, GLYPH)
    }
    // The mark inside each filled circle (check, "!", "×") is a shape on its circle.
    check(theme, "mark on the OK circle", c.glyphMark, c.glyphOk, GLYPH)
    check(theme, "mark on the WARN circle", c.glyphMark, c.glyphWarn, GLYPH)
    check(theme, "mark on the FAIL circle", c.glyphMark, c.glyphFail, GLYPH)
    // A usage bar on its track, neutral and warm, and the lines of a chart on the page and on a card.
    check(theme, "usage on its track", c.usage, s.surfaceContainerHighest, GLYPH)
    for ((surface, bg) in mapOf("background" to s.background, "surfaceContainer" to s.surfaceContainer)) {
      check(theme, "usage on $surface", c.usage, bg, GLYPH)
      check(theme, "usageSoft on $surface", c.usageSoft, bg, GLYPH)
    }
    check(theme, "the two lines of a chart apart", c.usage, c.usageSoft, APART)
    // A notice: its title, reason, parts and icon and the accent of its fixes on the container of each tone;
    // inline, its icon on the page and on a card; the technical details on their inset block.
    val notices = mapOf("neutral" to c.noticeNeutral, "positive" to c.noticePositive, "caution" to c.noticeCaution, "critical" to c.noticeCritical)
    for ((tone, n) in notices) {
      for ((text, fg) in mapOf("its title and a part's title" to n.content, "its reason and a part's words" to n.secondary, "primary" to s.primary)) {
        check(theme, "$text on the $tone notice", fg, n.container, TEXT)
      }
      check(theme, "$tone notice icon on its container", n.content, n.container, GLYPH)
      check(theme, "$tone notice icon on the page", n.glyph, s.background, GLYPH)
      check(theme, "$tone notice icon on a card", n.glyph, s.surfaceContainer, GLYPH)
    }
    // The colors a log line asks for with escape codes: on the log, on the tint of a line that just came, on an error line,
    // and the text of the line and every one of them on each background a code can ask for.
    assertEquals("$theme: sixteen ANSI colors", 16, c.ansi.size)
    assertEquals("$theme: sixteen ANSI backgrounds", 16, c.ansiWash.size)
    val logInks = c.ansi.mapIndexed { i, color -> "ANSI $i" to color } + listOf("onSurface" to s.onSurface)
    for ((surface, bg) in mapOf("the log" to s.surfaceContainerLowest, "an arrival tint" to s.surfaceContainerHighest, "an error line" to c.logErrorWash)) {
      c.ansi.forEachIndexed { i, fg -> check(theme, "ANSI $i on $surface", fg, bg, TEXT) }
    }
    c.ansiWash.forEachIndexed { w, wash ->
      for ((text, fg) in logInks) check(theme, "$text on ANSI background $w", fg, wash, TEXT)
    }
    // An error line's words on its wash: its text, a sidecar's, the time, the level words, the red of what was thrown, a source's name.
    val errorInks = listOf("onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant, "textTertiary" to c.textTertiary, "healthWarn" to c.healthWarn, "healthFail" to c.healthFail) + c.series.mapIndexed { i, color -> "series $i" to color }
    for ((text, fg) in errorInks) check(theme, "$text on an error line", fg, c.logErrorWash, TEXT)
    // The fail glyph on the wash.
    check(theme, "fail glyph on an error line", c.glyphFail, c.logErrorWash, GLYPH)
    check(theme, "onSurface on technical details", s.onSurface, s.surfaceContainerLowest, TEXT)
    // A tonal button.
    check(theme, "onSecondaryContainer on secondaryContainer", s.onSecondaryContainer, s.secondaryContainer, TEXT)
    // A disabled tab ("Events 0") on the tab row, the page's surface: its words still read, yet fainter than any
    // text that can be used, and far from the enabled tabs beside it.
    check(theme, "textDisabled on background", c.textDisabled, s.background, DISABLED)
    assertTrue("$theme: textDisabled reads as disabled, under $TEXT", ratio(c.textDisabled, s.background) < TEXT)
    check(theme, "a disabled tab apart from an enabled one", c.textDisabled, s.onSurfaceVariant, DISABLED)
  }

  @Test
  fun theRatioMatchesWcag() {
    assertEquals(21.0, ratio(Color.Black, Color.White), 0.001)
    assertEquals(1.0, ratio(Color.White, Color.White), 0.001)
    // #777777 on white is the textbook pair just under 4.5.
    assertEquals(4.48, ratio(Color(0xFF777777), Color.White), 0.01)
  }

  @Test
  fun aNoticeIsFilledWithItsTone() {
    for ((theme, c, s) in listOf(Triple("light", LightColors, LightScheme), Triple("dark", DarkColors, DarkScheme))) {
      // A critical notice is the status fill itself; each tone stands apart from the cards around it and from the others.
      assertEquals("$theme: a critical notice fills with errorContainer", s.errorContainer, c.noticeCritical.container)
      val fills = listOf(c.noticeNeutral, c.noticePositive, c.noticeCaution, c.noticeCritical).map { it.container }
      assertEquals("$theme: four tones, four fills", 4, fills.toSet().size)
      for (n in listOf(c.noticePositive, c.noticeCaution, c.noticeCritical)) assertTrue("$theme: a tone is not a card's gray", n.container != s.surfaceContainer)
    }
    // In dark the caution fill is calmer than the palette's warn container, which reads as olive brown: less saturated.
    val chroma = { c: Color -> maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue) }
    assertTrue("dark: a calm caution fill", chroma(DarkColors.noticeCaution.container) < chroma(DarkColors.healthWarnContainer) * 0.6f)
  }

  @Test
  fun anAnsiBackgroundIsAWash() {
    for ((theme, c, s) in listOf(Triple("light", LightColors, LightScheme), Triple("dark", DarkColors, DarkScheme))) {
      // Faint, as a notice's wash is: a code never outshouts the fill of what Lookout flags.
      for (wash in c.ansiWash) assertTrue("$theme: an ANSI background is faint", ratio(wash, s.surfaceContainerLowest) < 1.35)
    }
  }

  @Test
  fun darkPairsAreReadable()= check("dark", DarkScheme, DarkColors)

  @Test
  fun lightPairsAreReadable() = check("light", LightScheme, LightColors)

  private companion object {
    const val TEXT = 4.5
    const val GLYPH = 3.0

    /** A disabled control: WCAG asks nothing of it; held at 2:1 so its words still read. */
    const val DISABLED = 2.0

    /** Two lines of one hue are told apart by their lightness. */
    const val APART = 1.5
  }
}
