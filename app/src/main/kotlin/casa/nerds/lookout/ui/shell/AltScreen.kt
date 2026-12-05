package casa.nerds.lookout.ui.shell

/**
 * Follows one thing in a command's output: whether a full-screen program (vi, less) has it on
 * the terminal's alternate screen, which programs switch with the private modes 47, 1047 and
 * 1049. A session cut short inside such a program has to be taken back to the main screen
 * before anything is written under the scrollback, and only then: leaving the alternate screen
 * while on the main one moves the cursor to a stale place.
 */
class AltScreen {
  /** Whether the output so far left the terminal on the alternate screen. */
  var active = false
    private set

  // The end of the last chunk: a switch may be cut in two by the network.
  private var tail = ""

  fun feed(bytes: ByteArray) {
    val text = tail + String(bytes, Charsets.ISO_8859_1)
    SWITCH.findAll(text).lastOrNull()?.let { active = it.groupValues[1] == "h" }
    tail = text.takeLast(LONGEST - 1)
  }

  /** Forgets the screen of a session that ended. */
  fun reset() {
    active = false
    tail = ""
  }

  private companion object {
    val SWITCH = Regex("\u001b\\[\\?(?:47|1047|1049)([hl])")

    /** The length of the longest switch, `ESC [ ? 1 0 4 9 h`. */
    const val LONGEST = 8
  }
}
