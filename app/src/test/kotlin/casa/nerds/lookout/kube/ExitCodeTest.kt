package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test

/** What is said of the exit code of a container. */
class ExitCodeTest {
  private fun ended(code: Int, reason: String? = null) = PodTrouble.ended(EndedRun(code, reason, Duration.ofSeconds(3))).en()

  @Test
  fun aCodeWithACommonMeaningIsToldInWords() {
    assertEquals("Exit 127 (command not found) after 3 s", ended(127))
    assertEquals("Exit 137 (killed) after 3 s", ended(137))
    assertEquals("Exit 139 (segmentation fault) after 3 s", ended(139))
    assertEquals("Exit 143 (asked to stop) after 3 s", ended(143))
  }

  @Test
  fun aCodeOfTheProgramStaysANumber() {
    assertEquals("Exit 1 after 3 s", ended(1))
    assertEquals("Exit 255 after 3 s", ended(255))
  }

  @Test
  fun aReasonSaysMoreThanItsCode() {
    assertEquals("OOMKilled after 3 s", ended(137, "OOMKilled"))
  }
}
