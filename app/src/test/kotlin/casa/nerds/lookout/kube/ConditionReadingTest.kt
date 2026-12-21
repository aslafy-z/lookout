package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionReadingTest {

  private fun read(type: String, status: String, reason: String? = null) = ConditionReadings.read(Condition(type, status, reason, null))

  private fun ConditionReading.said() = verdict to words?.en()

  @Test
  fun aConditionSaysWhatItMeansWhicheverWayItsTypeIsNamed() {
    assertEquals(Verdict.BROKEN to "Not ready", read("Ready", "False").said())
    assertEquals(Verdict.FINE to "Ready", read("Ready", "True").said())
    assertEquals(Verdict.LOOK to "Disk pressure", read("DiskPressure", "True").said())
    assertEquals(Verdict.FINE to "No memory pressure", read("MemoryPressure", "False").said())
    assertEquals(Verdict.FINE to "Network set up", read("NetworkUnavailable", "False").said())
    assertEquals(Verdict.BROKEN to "Failed", read("Failed", "True").said())
  }

  @Test
  fun aFactOrASettledControllerAsksForNothing() {
    // A claim in use, a Flux object at rest, a CRD of the Gateway API.
    assertEquals(Verdict.FINE to "In use", read("Unused", "False").said())
    assertEquals(Verdict.FINE to "Reconciled", read("Reconciling", "False").said())
    assertEquals(Verdict.FINE, read("KubernetesAPIApprovalPolicyConformant", "False").verdict)
    assertEquals(Verdict.FINE to "Not being issued", read("Issuing", "False", "Issued").said())
    assertEquals(Verdict.WAITING to "Being issued", read("Issuing", "True").said())
  }

  @Test
  fun theReasonTellsAnEndFromARest() {
    assertEquals(Verdict.LOOK to "Last issuance failed", read("Issuing", "False", "Failed").said())
    assertEquals(Verdict.BROKEN to "Rollout past its deadline", read("Progressing", "False", "ProgressDeadlineExceeded").said())
    assertEquals(Verdict.FINE to "Rolled out", read("Progressing", "True", "NewReplicaSetAvailable").said())
  }

  @Test
  fun anUnknownTypeOrStatusIsWrittenAsTheClusterDoes() {
    val other = read("PolicyApproved", "False", "NotEvaluated")
    assertEquals(Verdict.LOOK, other.verdict)
    assertNull(other.words)
    assertEquals("PolicyApproved=False", other.written)
    assertEquals(Verdict.WAITING to null, read("Ready", "Unknown").said())
  }

  @Test
  fun theWorstComesFirstThenTheNewest() {
    fun at(type: String, status: String, hour: Int) = Condition(type, status, null, null, since = Instant.parse("2026-12-10T%02d:00:00Z".format(hour)))
    val read = ConditionReadings.of(listOf(at("PodScheduled", "True", 9), at("DiskPressure", "True", 1), at("PIDPressure", "True", 3), at("Ready", "False", 2)))
    assertEquals(listOf("Ready", "PIDPressure", "DiskPressure", "PodScheduled"), read.map { it.type })
  }

  @Test
  fun aSectionIsTheNewsOnlyForWhatNothingAboveTells() {
    val conditions = listOf(Condition("Ready", "False", "DoesNotExist", "Issuing certificate as Secret does not exist"), Condition("DiskPressure", "True", null, "kubelet has disk pressure"))
    val readings = ConditionReadings.of(conditions)
    assertEquals(setOf("Ready"), ConditionReadings.told(conditions, null, headline = true, rollout = false))
    assertEquals(setOf("DiskPressure"), ConditionReadings.told(conditions, "NodeNotReady: kubelet has disk pressure", headline = false, rollout = false))
    assertTrue(ConditionReadings.news(readings, setOf("Ready")))
    assertFalse(ConditionReadings.news(readings, setOf("Ready", "DiskPressure")))
    val rollout = listOf(Condition("Progressing", "False", "ProgressDeadlineExceeded", "x"), Condition("Available", "True", null, "y"))
    assertEquals(setOf("Progressing"), ConditionReadings.told(rollout, null, headline = false, rollout = true))
  }
}
