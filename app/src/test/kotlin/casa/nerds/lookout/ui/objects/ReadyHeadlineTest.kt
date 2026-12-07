package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadyHeadlineTest {

  @Test
  fun aSurgeReadsAsAllReadyNotMoreThanAll() {
    assertEquals("4 of 4 ready", ObjectViewModel.readyOf(ready = 5, want = 4).en())
  }

  @Test
  fun fewerReadyThanWantedReadsAsItIs() {
    assertEquals("2 of 4 ready", ObjectViewModel.readyOf(ready = 2, want = 4).en())
    assertEquals("0 of 0 ready", ObjectViewModel.readyOf(ready = 1, want = 0).en())
  }
}
