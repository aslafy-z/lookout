package casa.nerds.lookout.ui.shell

/** Tells an image without a shell from a shell that ended, by how the session ended. */
object NoShell {
  /** The exit codes a container runtime gives a command it could not run: not executable, and not found. */
  private val NOT_RUN = setOf(126, 127)

  /** Whether [problem], the words of a runtime that could not start a command, says the image has no such program. */
  fun missing(problem: String?): Boolean = problem != null && ("executable file not found" in problem || "no such file or directory" in problem)

  /**
   * Whether a terminal session that ended with [exit] or [problem] never had a shell to run.
   * Some runtimes say so in words, others end the command with 126 or 127; those codes count
   * only while nothing was [typed], since a shell also exits with the code of its last command.
   */
  fun terminal(exit: Int?, problem: String?, typed: Boolean): Boolean = missing(problem) || (!typed && exit in NOT_RUN)

  /** Whether plain `sh` is still to be tried once [shell] could not run: an image without `bash`, or without the program asked for, often has it. */
  fun trySh(shell: List<String>): Boolean = shell.firstOrNull()?.substringAfterLast('/') != "sh"
}
