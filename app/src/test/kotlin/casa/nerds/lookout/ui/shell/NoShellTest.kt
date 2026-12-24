package casa.nerds.lookout.ui.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoShellTest {

  @Test
  fun theRuntimesWordsForAMissingProgramAreRecognised() {
    assertTrue(NoShell.missing("""Internal error occurred: error executing command in container: failed to exec in container: failed to start exec "ab12": OCI runtime exec failed: exec failed: unable to start container process: exec: "sh": executable file not found in ${'$'}PATH: unknown"""))
    assertTrue(NoShell.missing("""OCI runtime exec failed: exec failed: unable to start container process: exec: "/bin/sh": stat /bin/sh: no such file or directory: unknown"""))
    assertFalse(NoShell.missing("""pods "web-1" is forbidden: cannot create resource "pods/exec""""))
    assertFalse(NoShell.missing("The connection dropped: Software caused connection abort"))
    assertFalse(NoShell.missing(null))
  }

  @Test
  fun aTerminalThatEndsAtOnceWith126Or127HadNoShell() {
    assertTrue(NoShell.terminal(exit = 127, problem = null, typed = false))
    assertTrue(NoShell.terminal(exit = 126, problem = null, typed = false))
    assertTrue(NoShell.terminal(exit = null, problem = """exec: "sh": executable file not found in ${'$'}PATH""", typed = false))
  }

  @Test
  fun aShellThatRanAndExitedIsNotMistakenForAMissingOne() {
    // `exit` after a command that was not found leaves the shell with 127 too.
    assertFalse(NoShell.terminal(exit = 127, problem = null, typed = true))
    assertFalse(NoShell.terminal(exit = 0, problem = null, typed = false))
    assertFalse(NoShell.terminal(exit = 137, problem = null, typed = false))
    assertFalse(NoShell.terminal(exit = null, problem = "The connection dropped", typed = false))
  }

  @Test
  fun plainShIsWorthATryAfterAnythingElse() {
    assertTrue(NoShell.trySh(listOf("bash")))
    assertTrue(NoShell.trySh(listOf("bash", "-c")))
    assertTrue(NoShell.trySh(listOf("/usr/bin/zsh", "-l")))
    assertFalse(NoShell.trySh(listOf("sh")))
    assertFalse(NoShell.trySh(listOf("/bin/sh", "-c")))
  }
}
