package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.text.raw
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertmanagerModuleTest {
  private val am = Integration(IntegrationKind.ALERTMANAGER, raw(""))

  private fun alert(name: String, severity: String) = AmAlert(labels = mapOf("alertname" to name, "severity" to severity), fingerprint = name)

  @Test
  fun beforeTheFirstReadNoCountIsKnown() {
    assertEquals(Firing(count = null, critical = 0, items = emptyList()), AlertmanagerModule.firing(null))
    assertEquals(0, AlertmanagerModule.firing(am to emptyList()).count)
  }

  @Test
  fun aReadTellsItsAlertsAsFiringAndNotAsObjects() {
    val told = ModuleRead.of(AlertmanagerModule, am to listOf(alert("Down", "critical"), alert("Slow", "warning")), Instant.EPOCH)
    assertEquals(2, told.firing?.count)
    assertEquals(1, told.firing?.critical)
    assertEquals(listOf("Down"), told.firing?.items?.map { it.name })
    assertEquals(emptyList<AttentionItem>(), told.trouble)
  }

  @Test
  fun itAloneTellsOfAlerts() {
    assertEquals(listOf<IntegrationModule<*>>(AlertmanagerModule), IntegrationModules.alerting)
  }
}
