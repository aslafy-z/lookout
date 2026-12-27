package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What stands over the alerts while some cannot fire or arrive. */
class AlertRulesCardTest {
  @Test
  fun aShortErrorIsSaidAndALongOneIsUnderDetails() {
    val short = AttentionItem.AlertRules("vmalert", 1, 3, "many-to-many matching").card()!!
    assertEquals("Alerts not evaluated", short.title.en())
    assertEquals("1 of 3 alert rules fail in vmalert\nmany-to-many matching", short.body?.en())
    assertNull(short.detail)
    assertEquals(Tone.CAUTION, short.tone)

    val error = "failed to execute query: " + "cannot connect to the store ".repeat(5).trim()
    val long = AttentionItem.AlertRules("vmalert", 3, 3, error).card()!!
    assertEquals("3 of 3 alert rules fail in vmalert", long.body?.en())
    assertEquals(error, long.detail?.en())
    assertEquals("every alert is silent", Tone.CRITICAL, long.tone)
  }

  @Test
  fun theServicesOfTheEnginesItNamesOpenFromIt() {
    fun found(kind: IntegrationKind, name: String?) = Integration(kind, raw(""), name?.let { ServiceRef("monitoring", it, 8880) })
    val all = listOf(found(IntegrationKind.VMALERT, "vmalert"), found(IntegrationKind.PROMETHEUS, "prometheus"), found(IntegrationKind.ALERTMANAGER, "alertmanager"), found(IntegrationKind.VMALERT, null))
    val item = AttentionItem.AlertRules(listOf(IntegrationKind.VMALERT, IntegrationKind.PROMETHEUS).joinToString { it.title }, 1, 3, null)
    assertEquals(listOf("vmalert", "prometheus"), item.services(all).map { it.name })
  }
}
