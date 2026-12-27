package casa.nerds.lookout.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class PastedTest {
  @Test
  fun aTextKeepsItsLinesAndItsTabs() {
    assertEquals("for i in 1 2\ndo\n\techo \$i\ndone\n", Pasted.readable("for i in 1 2\r\ndo\r\n\techo \$i\rdone\n"))
    assertEquals("echo caf\u00e9 \u2192 \ud83d\ude80", Pasted.readable("echo caf\u00e9 \u2192 \ud83d\ude80"))
  }

  @Test
  fun controlCharactersAreLeftOut() {
    assertEquals("a[201~\nb", Pasted.readable("a\u001b[201~\nb"))
    assertEquals("ls # end", Pasted.readable("\u202els\u202c \u2067# end\u2069"))
    assertEquals("ab201~c", Pasted.readable("a\u0003b\u009b201~\u0000c\u007f"))
  }
}
