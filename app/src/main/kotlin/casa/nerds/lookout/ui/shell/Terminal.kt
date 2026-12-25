package casa.nerds.lookout.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * A terminal emulator as the shell screen uses it: bytes in, a grid on screen, typed bytes out.
 * The library that parses escape sequences and draws the grid stays behind this, in
 * [TermlibTerminal]. It keeps its scrollback for as long as it lives, in memory only.
 */
interface Terminal {
  /** What typing produced, as the bytes to send to the command. Called on the main thread. */
  var onInput: (ByteArray) -> Unit

  /** The grid as it was last laid out, for the command to learn its terminal's size. Called on the main thread. */
  var onResize: (columns: Int, rows: Int) -> Unit

  /** Sticky Ctrl: once on, it applies to the next key typed or to [cursor], then turns itself off. */
  var ctrl: Boolean

  /** Interprets [bytes] the command printed. Safe from any thread. */
  fun feed(bytes: ByteArray)

  /** A cursor key, encoded for the cursor mode the application on screen asked for. */
  fun cursor(arrow: Arrow)

  /** Types [text] as a paste, bracketed when the application asked for that, without what [Pasted.readable] leaves out. */
  fun paste(text: String)

  /** Copies the scrollback and the screen to the clipboard, and returns that text; null while the terminal is not on screen. */
  fun copyAll(): String?

  /**
   * Gives the grid the theme's colors again. The emulator has been seen to fall back to its own
   * black and white after a full-screen program, until the next redraw; the screen calls this
   * when such a program leaves.
   */
  fun recolor()

  /** Frees the emulator; nothing may be called after it. */
  fun close()

  /**
   * The grid, at [fontSize] sp. It sizes itself to the room it gets and reports that through
   * [onResize]. With [typing] the keyboard opens and what is typed reaches [onInput]; without,
   * the scrollback can still be scrolled, selected and copied.
   */
  @Composable fun Screen(fontSize: Int, typing: Boolean, modifier: Modifier)
}

/** Where terminals come from. */
object Terminals {
  /** Whether this phone can run the emulator: its native library ships for the phone's processor and loads. */
  val available: Boolean by lazy { runCatching { System.loadLibrary(TermlibTerminal.LIBRARY) }.isSuccess }

  fun create(): Terminal = TermlibTerminal()
}
