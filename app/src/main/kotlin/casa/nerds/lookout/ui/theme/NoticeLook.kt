package casa.nerds.lookout.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import casa.nerds.lookout.data.Tone

/**
 * Design branch only: the looks a notice can take while the owner compares them (issue #164).
 * [MAIN] is the notice as it is on main.
 */
enum class NoticeLook { MAIN, FILLED, BAR, GRAY }

/**
 * The colors of a notice of [tone] in one of the design looks: [fill] the container, [title] and
 * [body] its words, [mark] its glyph or icon, [bar] the leading bar (transparent where the look
 * has none).
 */
data class NoticeLookColors(val fill: Color, val title: Color, val body: Color, val mark: Color, val bar: Color)

@Composable
fun noticeLookColors(look: NoticeLook, tone: Tone): NoticeLookColors {
  val c = LookoutTheme.colors
  val s = MaterialTheme.colorScheme
  val glyph =
    when (tone) {
      Tone.NEUTRAL -> s.onSurfaceVariant
      Tone.POSITIVE -> c.healthOk
      Tone.CAUTION -> c.glyphWarn
      Tone.CRITICAL -> c.glyphFail
    }
  return when (look) {
    // The Argo CD condition card of before #45, for every tone: the status container and its words.
    NoticeLook.FILLED ->
      when (tone) {
        Tone.NEUTRAL -> NoticeLookColors(s.surfaceContainerHigh, s.onSurface, s.onSurfaceVariant, glyph, Color.Transparent)
        Tone.POSITIVE -> NoticeLookColors(c.healthOkContainer, c.onHealthOkContainer, c.onHealthOkContainer, glyph, Color.Transparent)
        Tone.CAUTION -> NoticeLookColors(c.healthWarnContainer, c.onHealthWarnContainer, c.onHealthWarnContainer, glyph, Color.Transparent)
        Tone.CRITICAL -> NoticeLookColors(s.errorContainer, s.onErrorContainer, s.onErrorContainer, glyph, Color.Transparent)
      }
    // The container gray of a note, the tone in a bar along the start edge and in the icon.
    NoticeLook.BAR -> NoticeLookColors(s.surfaceContainer, s.onSurface, s.onSurfaceVariant, glyph, if (tone == Tone.NEUTRAL) s.outlineVariant else glyph)
    // The container gray of a note, the tone in the glyph alone.
    NoticeLook.GRAY, NoticeLook.MAIN -> NoticeLookColors(s.surfaceContainer, s.onSurface, s.onSurfaceVariant, glyph, Color.Transparent)
  }
}
