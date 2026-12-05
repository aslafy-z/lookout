package casa.nerds.lookout.ui.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AltScreenTest {

  private val screen = AltScreen()

  private fun feed(text: String) = screen.feed(text.toByteArray())

  @Test
  fun aFullScreenProgramEntersAndLeaves() {
    assertFalse(screen.active)
    feed("/ # vi notes\r\n\u001b[?1049h\u001b[2J~\r\n~")
    assertTrue(screen.active)
    feed("\u001b[24;1H\u001b[K\u001b[?1049l/ # ")
    assertFalse(screen.active)
  }

  @Test
  fun theLastSwitchOfAChunkWins() {
    feed("\u001b[?1049h\u001b[?1049l\u001b[?47h")
    assertTrue(screen.active)
    feed("\u001b[?1047l")
    assertFalse(screen.active)
  }

  @Test
  fun aSwitchCutInTwoByTheNetworkStillCounts() {
    feed("less\r\n\u001b[?10")
    assertFalse(screen.active)
    feed("49h\u001b[H")
    assertTrue(screen.active)
    feed("\u001b")
    feed("[?1049")
    assertTrue(screen.active)
    feed("l")
    assertFalse(screen.active)
  }

  @Test
  fun otherModesAndPlainTextChangeNothing() {
    feed("\u001b[?25l\u001b[?1h\u001b[?2004h?1049h and 1049l in plain text")
    assertFalse(screen.active)
    feed("\u001b[?1049h")
    feed("\u001b[?25h\u001b[0m héllo")
    assertTrue(screen.active)
  }

  @Test
  fun aNewSessionStartsOnTheMainScreen() {
    feed("\u001b[?1049h")
    screen.reset()
    assertFalse(screen.active)
    feed("9l")
    assertFalse(screen.active)
  }
}
