package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class ConditionReadingTest {

  private fun read(type: String, status: String, reason: String? = null) = ConditionReadings.read(Condition(type, status, reason, null))

  @Test
  fun polarityPicksTheVerdictAndTheWords() {
    assertEquals(Verdict.BROKEN to "Not ready", read("Ready", "False").let { it.verdict to it.state.en() })
    assertEquals(Verdict.FINE to "No memory pressure", read("MemoryPressure", "False").let { it.verdict to it.state.en() })
    assertEquals(Verdict.LOOK to "Disk pressure", read("DiskPressure", "True").let { it.verdict to it.state.en() })
    assertEquals(Verdict.FINE to "Network available", read("NetworkUnavailable", "False").let { it.verdict to it.state.en() })
    assertEquals(Verdict.FINE to "In use", read("Unused", "False").let { it.verdict to it.state.en() })
    assertEquals(Verdict.WAITING to "Ready: unknown", read("Ready", "Unknown").let { it.verdict to it.state.en() })
    assertEquals(Verdict.LOOK to "Disruption allowed: no", read("DisruptionAllowed", "False").let { it.verdict to it.state.en() })
    assertEquals(Verdict.BROKEN to "Not progressing", read("Progressing", "False", "ProgressDeadlineExceeded").let { it.verdict to it.state.en() })
    assertEquals("Rolled out", read("Progressing", "True", "NewReplicaSetAvailable").state.en())
    assertEquals(Verdict.LOOK, read("Issuing", "False", "Failed").verdict)
    assertEquals(Verdict.INFO, read("KubernetesAPIApprovalPolicyConformant", "False").verdict)
    assertEquals(Verdict.FINE, read("Reconciling", "False").verdict)
  }

  @Test
  fun humanizesTypes() {
    assertEquals("PID pressure", ConditionReadings.humanize("PIDPressure"))
    assertEquals("Kubernetes API approval policy conformant", ConditionReadings.humanize("KubernetesAPIApprovalPolicyConformant"))
  }

  @Test
  fun ordersWhatAsksForAPersonFirst() {
    val at = Instant.parse("2026-12-07T10:00:00Z")
    val list = listOf(Condition("Ready", "True", null, null, since = at), Condition("DiskPressure", "True", null, null, since = at.minusSeconds(60)), Condition("Available", "False", null, null))
    assertEquals(listOf("Available", "DiskPressure", "Ready"), ConditionReadings.of(list).map { it.type })
  }
}
