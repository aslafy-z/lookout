package casa.nerds.lookout.ui.logs

/**
 * The look SGR codes give a run of a log line: [fg] and [bg] are slots of the sixteen ANSI colors
 * (0 to 7, then their bright half 8 to 15), or [NONE] for the log's own.
 */
data class AnsiStyle(
  val fg: Int = NONE,
  val bg: Int = NONE,
  val bold: Boolean = false,
  val dim: Boolean = false,
  val italic: Boolean = false,
  val underline: Boolean = false,
) {
  companion object {
    const val NONE = -1
    val PLAIN = AnsiStyle()
  }
}

/** [style] over the characters from [start] to [end] (excluded) of a line's clean text. */
data class AnsiRun(val start: Int, val end: Int, val style: AnsiStyle)

/** A line without its escape codes, and the [runs] of it the codes styled, in order, none plain. */
class AnsiText(val text: String, val runs: List<AnsiRun>) {
  /** The text from [from] on, with the runs over it moved along. */
  fun drop(from: Int): AnsiText {
    if (from <= 0) return this
    return AnsiText(text.substring(from), runs.mapNotNull { r -> if (r.end <= from) null else AnsiRun(maxOf(r.start, from) - from, r.end - from, r.style) })
  }

  /** [prefix] and the text, the runs moved past it. */
  fun after(prefix: String): AnsiText = AnsiText(prefix + text, runs.map { AnsiRun(it.start + prefix.length, it.end + prefix.length, it.style) })
}

/**
 * Reads the escape codes of a log line as a terminal would, keeping only text: SGR codes (`ESC [
 * … m`) become [AnsiRun]s, every other code goes (cursor moves, erasing, a window title, the
 * address of an OSC 8 link, whose text stays) and so do the control characters but the tab (a
 * stray `\r`, a bell, a backspace). A code the line ends in the middle of goes too, and a string
 * code (OSC, DCS) never closed runs to the end of the line, as in a terminal.
 *
 * The bare form, `[32m` with its escape byte lost on the way (a collector that drops control
 * characters), is read only in a line without an escape byte that holds a bare reset `[0m`,
 * and never where the escape is written out as text (`\u001b[`, `\x1b[` in a JSON or quoted
 * string, which a structured reading decodes) nor right before a `]` with no style open:
 * elsewhere `[5m]` is a duration or an index, while `[[32mINFO[0m]` closes its level.
 *
 * 256 colors and 24-bit colors take the slot of the nearest of the sixteen by hue and lightness,
 * so the theme's colors, made readable on the log, are the only ones a line can show.
 */
object Ansi {
  private const val ESC = '\u001b'
  private const val CSI8 = '\u009b'
  private const val OSC8 = '\u009d'
  private const val BEL = '\u0007'
  private const val ST8 = '\u009c'
  private const val BARE_RESET = "[0m"

  /** An escape byte written out as text before a `[`: `\u001b[`, `\x1b[`, `\033[`, `\e[`. */
  private val WRITTEN_ESC = Regex("""\\(?:u001[bB]|x1[bB]|033|e)\[""")

  /** The longest bare code read: more is not a code. */
  private const val BARE_MAX = 32

  fun parse(raw: String): AnsiText {
    if (!needsWork(raw)) return AnsiText(raw, emptyList())
    val bare = raw.indexOf(ESC) < 0 && raw.indexOf(CSI8) < 0 && raw.contains(BARE_RESET) && !WRITTEN_ESC.containsMatchIn(raw)
    val out = StringBuilder(raw.length)
    val runs = ArrayList<AnsiRun>()
    var style = AnsiStyle.PLAIN
    var from = 0

    fun restyle(next: AnsiStyle) {
      if (next == style) return
      if (style != AnsiStyle.PLAIN && out.length > from) {
        val last = runs.lastOrNull()
        if (last != null && last.end == from && last.style == style) runs[runs.lastIndex] = last.copy(end = out.length) else runs += AnsiRun(from, out.length, style)
      }
      style = next
      from = out.length
    }

    var i = 0
    val n = raw.length
    while (i < n) {
      val c = raw[i]
      when {
        c == ESC ->
          i =
            when (raw.getOrNull(i + 1)) {
              null -> n
              '[' -> csi(raw, i + 2) { params -> restyle(sgr(params, style)) }
              ']', 'P', 'X', '^', '_' -> stringEnd(raw, i + 2)
              else -> escEnd(raw, i + 1)
            }
        c == CSI8 -> i = csi(raw, i + 1) { params -> restyle(sgr(params, style)) }
        c == OSC8 || c == '\u0090' || c == '\u0098' || c == '\u009e' || c == '\u009f' -> i = stringEnd(raw, i + 1)
        bare && c == '[' -> {
          val end = bareEnd(raw, i + 1)
          // Before a `]` a bare code is text (`[5m]`) unless it closes a style that is open (`[[32mINFO[0m]`).
          if (end > 0 && (raw.getOrNull(end + 1) != ']' || style != AnsiStyle.PLAIN)) {
            restyle(sgr(raw.substring(i + 1, end), style))
            i = end + 1
          } else {
            out.append(c)
            i++
          }
        }
        isControl(c) -> i++
        else -> {
          out.append(c)
          i++
        }
      }
    }
    restyle(AnsiStyle.PLAIN)
    return AnsiText(out.toString(), runs)
  }

  /** [raw] without its codes. */
  fun strip(raw: String): String = if (needsWork(raw)) parse(raw).text else raw

  /** Whether [raw] holds a code or a control character: most lines do not, and are kept as they are. */
  private fun needsWork(raw: String): Boolean {
    for (c in raw) if (isControl(c)) return true
    return raw.contains(BARE_RESET)
  }

  /** C0 controls but the tab, DEL, and the C1 range. */
  private fun isControl(c: Char): Boolean = c < ' ' && c != '\t' || c in '\u007f'..'\u009f'

  /**
   * Reads a CSI code whose parameters start at [at]; [onSgr] gets those of an SGR code. Returns
   * where the line goes on: after the code, or, cut by a character a code cannot hold, at it.
   */
  private inline fun csi(raw: String, at: Int, onSgr: (String) -> Unit): Int {
    var j = at
    while (j < raw.length && raw[j] in '0'..'?') j++
    val paramsEnd = j
    while (j < raw.length && raw[j] in ' '..'/') j++
    if (j >= raw.length) return raw.length
    val final = raw[j]
    if (final !in '@'..'~') return j
    // A private code (`ESC [ ? 25 h`, `ESC [ > 4 m`) or one with intermediates is not SGR.
    val params = raw.substring(at, paramsEnd)
    if (final == 'm' && paramsEnd == j && params.firstOrNull()?.let { it in "<=>?" } != true) onSgr(params)
    return j + 1
  }

  /** The end of a string code (OSC, DCS, SOS, PM, APC) starting at [at]: past its BEL or ST, else the line's end. */
  private fun stringEnd(raw: String, at: Int): Int {
    var j = at
    while (j < raw.length) {
      when (raw[j]) {
        BEL, ST8 -> return j + 1
        ESC -> return if (raw.getOrNull(j + 1) == '\\') j + 2 else j
      }
      j++
    }
    return raw.length
  }

  /** The end of a short escape (`ESC 7`, `ESC ( B`) whose bytes start at [at]: intermediates, then one final. */
  private fun escEnd(raw: String, at: Int): Int {
    var j = at
    while (j < raw.length && raw[j] in ' '..'/') j++
    return if (j < raw.length && raw[j] in '0'..'~') j + 1 else j
  }

  /** The index of the `m` closing a bare code whose parameters start at [at], else -1. */
  private fun bareEnd(raw: String, at: Int): Int {
    var j = at
    while (j < raw.length && j - at <= BARE_MAX) {
      val c = raw[j]
      if (c == 'm') return j
      if (c !in '0'..'9' && c != ';') return -1
      j++
    }
    return -1
  }

  /** [style] changed by the SGR [params]; what is not understood is passed over. */
  private fun sgr(params: String, style: AnsiStyle): AnsiStyle {
    if (params.isEmpty()) return AnsiStyle.PLAIN
    var s = style
    val parts = params.split(';')
    var k = 0
    while (k < parts.size) {
      val part = parts[k]
      if (':' in part) {
        // Sub-parameters: `38:5:n`, `38:2::r:g:b` (with a color space id) or `38:2:r:g:b`, `4:0`.
        val sub = part.split(':').map { it.toIntOrNull() }
        when (sub[0]) {
          38, 48 -> {
            val slot =
              when (sub.getOrNull(1)) {
                5 -> sub.getOrNull(2)?.let(::indexed)
                2 -> (if (sub.size >= 6) sub.subList(3, 6) else sub.drop(2).take(3)).takeIf { it.size == 3 && it.all { v -> v != null } }?.let { (r, g, b) -> rgb(r!!, g!!, b!!) }
                else -> null
              }
            if (slot != null) s = if (sub[0] == 38) s.copy(fg = slot) else s.copy(bg = slot)
          }
          4 -> s = s.copy(underline = sub.getOrNull(1) != 0)
        }
        k++
        continue
      }
      val code = if (part.isEmpty()) 0 else part.toIntOrNull()
      when (code) {
        null -> {}
        0 -> s = AnsiStyle.PLAIN
        1 -> s = s.copy(bold = true)
        2 -> s = s.copy(dim = true)
        3 -> s = s.copy(italic = true)
        4 -> s = s.copy(underline = true)
        22 -> s = s.copy(bold = false, dim = false)
        23 -> s = s.copy(italic = false)
        24 -> s = s.copy(underline = false)
        in 30..37 -> s = s.copy(fg = code - 30)
        39 -> s = s.copy(fg = AnsiStyle.NONE)
        in 40..47 -> s = s.copy(bg = code - 40)
        49 -> s = s.copy(bg = AnsiStyle.NONE)
        in 90..97 -> s = s.copy(fg = code - 90 + 8)
        in 100..107 -> s = s.copy(bg = code - 100 + 8)
        38, 48, 58 -> {
          // An extended color takes the parameters after it: `5;n` or `2;r;g;b`. 58 colors an underline, which is not drawn.
          val slot: Int?
          when (parts.getOrNull(k + 1)) {
            "5" -> {
              slot = parts.getOrNull(k + 2)?.toIntOrNull()?.let(::indexed)
              k += 2
            }
            "2" -> {
              val (r, g, b) = (k + 2..k + 4).map { parts.getOrNull(it)?.toIntOrNull() }
              slot = if (r != null && g != null && b != null) rgb(r, g, b) else null
              k += 4
            }
            else -> slot = null
          }
          if (slot != null && code == 38) s = s.copy(fg = slot)
          if (slot != null && code == 48) s = s.copy(bg = slot)
        }
      }
      k++
    }
    return s
  }

  /** The slot of 256-color [n]: itself for the first sixteen, else the nearest to its color; null out of range. */
  internal fun indexed(n: Int): Int? =
    when (n) {
      in 0..15 -> n
      in 16..231 -> {
        val v = n - 16
        rgb(CUBE[v / 36], CUBE[v / 6 % 6], CUBE[v % 6])
      }
      in 232..255 -> (8 + 10 * (n - 232)).let { rgb(it, it, it) }
      else -> null
    }

  /** The levels of each channel in the 6x6x6 cube of 256 colors. */
  private val CUBE = intArrayOf(0, 95, 135, 175, 215, 255)

  /**
   * The slot nearest to a 24-bit color: a gray by its lightness (the faint, the plain and the
   * strongest text), a hue by its sector of the color wheel (orange reads as yellow, the warn
   * color; pink as magenta, not the fail red), bright from a light tone. Null out of range.
   */
  internal fun rgb(r: Int, g: Int, b: Int): Int? {
    if (r !in 0..255 || g !in 0..255 || b !in 0..255) return null
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val lightness = (max + min) / 510f
    val chroma = max - min
    if (chroma < GRAY_CHROMA) return if (lightness < 0.65f) 8 else if (lightness < 0.85f) 7 else 15
    val hue =
      when (max) {
        r -> 60f * ((g - b).toFloat() / chroma).mod(6f)
        g -> 60f * ((b - r).toFloat() / chroma + 2)
        else -> 60f * ((r - g).toFloat() / chroma + 4)
      }
    val slot =
      when {
        hue < 15f || hue >= 345f -> 1
        hue < 70f -> 3
        hue < 160f -> 2
        hue < 200f -> 6
        hue < 255f -> 4
        else -> 5
      }
    return if (lightness > 0.6f) slot + 8 else slot
  }

  /** Below this spread of its channels a color is a gray. */
  private const val GRAY_CHROMA = 40
}
