package casa.nerds.lookout.ui.shell

enum class Arrow {
  UP,
  DOWN,
  LEFT,
  RIGHT,
}

/** One key of the row above the keyboard: what a phone keyboard lacks or hides. */
sealed interface ExtraKey {
  /** Sends [text], or [held] when the key is pressed long. */
  data class Send(val text: String, val held: String? = null) : ExtraKey

  /** A cursor key, which repeats while held. */
  data class Cursor(val arrow: Arrow) : ExtraKey

  /** Sticky Ctrl: applies to the next key, from this row or from the keyboard. */
  data object Ctrl : ExtraKey

  /** Pastes the clipboard, read at that tap only. */
  data object Paste : ExtraKey
}

/** The keys row of the terminal, and the bytes its keys stand for. */
object TerminalKeys {
  val ESCAPE = ExtraKey.Send("\u001b")

  /** Held, it is Shift+Tab, which terminals send as `ESC [ Z`. */
  val TAB = ExtraKey.Send("\t", held = "\u001b[Z")

  val ROW: List<ExtraKey> =
    listOf(
      ESCAPE,
      TAB,
      ExtraKey.Ctrl,
      ExtraKey.Cursor(Arrow.LEFT),
      ExtraKey.Cursor(Arrow.DOWN),
      ExtraKey.Cursor(Arrow.UP),
      ExtraKey.Cursor(Arrow.RIGHT),
      ExtraKey.Send("|", held = "&"),
      ExtraKey.Send("/", held = "\\"),
      ExtraKey.Send("-", held = "_"),
      ExtraKey.Send("~", held = "`"),
      ExtraKey.Paste,
    )

  /**
   * The widths of the keys of a row [total] wide, by their [weights], when each needs at least
   * [needed] for its label. Keys whose share is too narrow for their label take what it needs, the
   * others share the rest by weight; when the labels cannot all fit, each takes its part of the
   * row in proportion to its need, and its label shrinks to fit.
   */
  fun widths(total: Float, weights: List<Float>, needed: List<Float>): List<Float> {
    val sum = needed.sum()
    if (sum >= total) return needed.map { it * total / sum }
    val held = BooleanArray(weights.size)
    while (true) {
      val free = total - needed.indices.filter { held[it] }.sumOf { needed[it].toDouble() }.toFloat()
      val weight = weights.indices.filterNot { held[it] }.sumOf { weights[it].toDouble() }.toFloat()
      val share = { i: Int -> free * weights[i] / weight }
      val short = weights.indices.filter { !held[it] && needed[it] > share(it) }
      if (short.isEmpty()) return weights.indices.map { if (held[it]) needed[it] else share(it) }
      short.forEach { held[it] = true }
    }
  }

  /**
   * What a terminal sends for [text] from the keys row. With [ctrl], a single character that
   * has a control code becomes that code (Ctrl+C is 0x03); anything else goes as it is.
   */
  fun bytes(text: String, ctrl: Boolean): ByteArray {
    val code = if (ctrl && text.length == 1) control(text[0]) else null
    return if (code != null) byteArrayOf(code.toByte()) else text.toByteArray()
  }

  /**
   * The control code of Ctrl+[char]: letters and `@ [ \ ] ^ _` lose their upper bits, `?` is
   * DEL, and as in xterm space is NUL, `/` and `-` stand for `_`, `~` for `^` and `|` for `\`.
   * Null for a character Ctrl does not change.
   */
  fun control(char: Char): Int? =
    when (char) {
      in 'a'..'z' -> char.code - 'a'.code + 1
      in '@'..'_' -> char.code and 0x1f
      ' ' -> 0x00
      '?' -> 0x7f
      '/', '-' -> 0x1f
      '~' -> 0x1e
      '|' -> 0x1c
      else -> null
    }
}
