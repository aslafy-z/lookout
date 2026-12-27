package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.AlertInstance
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertWordsTest {
  private val now = Instant.parse("2026-12-25T12:00:00Z")

  private fun said(vararg since: String?) = AlertWords.firing(AttentionItem.Alert("TargetDown", since.mapIndexed { i, s -> AlertInstance("f$i", "api $i is down", since = s) }), now).en()

  @Test
  fun aCriticalAlertSaysForHowLongItFires() {
    assertEquals("Critical alert firing for 3 h · api 0 is down", said("2026-12-25T08:59:00Z"))
    assertEquals("2 critical alerts firing, the first for 2 d · api 0 is down", said("2026-12-23T11:00:00Z", "2026-12-25T11:00:00Z"))
    assertEquals("a clock behind that of Alertmanager", "Critical alert firing for 0 s · api 0 is down", said("2026-12-25T12:00:30Z"))
  }

  @Test
  fun anAlertWithoutAStartFiresAndNoMore() {
    assertEquals("Critical alert firing · api 0 is down", said(null))
    assertEquals("2 critical alerts firing · api 0 is down", said("soon", null))
  }
}
