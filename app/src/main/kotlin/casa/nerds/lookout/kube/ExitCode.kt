package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * What the exit code of a container says by convention: 126 and 127 are those of a shell that
 * cannot run a command, and 128 plus a number those of a process a signal ended. The codes a
 * program picks for itself mean nothing here.
 */
object ExitCode {
  private val WORDS =
    mapOf(
      126 to R.string.exit_not_executable,
      127 to R.string.exit_not_found,
      132 to R.string.exit_illegal_instruction,
      134 to R.string.exit_aborted,
      135 to R.string.exit_bus_error,
      136 to R.string.exit_arithmetic,
      137 to R.string.exit_killed,
      139 to R.string.exit_segfault,
      143 to R.string.exit_terminated,
    )

  /** What [code] says, in a few words that follow it; null for one without a common meaning. */
  fun words(code: Int): Txt? = WORDS[code]?.let { txt(it) }
}
