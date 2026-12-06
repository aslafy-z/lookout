package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.ObjectMeta
import casa.nerds.lookout.kube.ObjectReference
import org.junit.Assert.assertEquals
import org.junit.Test

class PodWarningsTest {

  private fun event(pod: String, reason: String, message: String?, at: String, type: String = "Warning", kind: String = "Pod") =
    KubeEvent(ObjectMeta(name = "$pod.$reason"), ObjectReference(kind = kind, name = pod, namespace = "media"), reason, message, type, lastTimestamp = at)

  @Test
  fun keepsTheLastWarningOfEachPod() {
    val events =
      listOf(
        event("db-0", "FailedMount", "timed out waiting for the condition", "2026-12-04T13:00:00Z"),
        event("db-0", "FailedAttachVolume", " volume is attached to another node\n", "2026-12-04T13:05:00Z"),
        event("db-0", "Scheduled", "assigned to wasabi", "2026-12-04T13:10:00Z", type = "Normal"),
        event("db", "FailedCreate", "quota", "2026-12-04T13:10:00Z", kind = "StatefulSet"),
        event("db-1", "BackOff", null, "2026-12-04T13:10:00Z"),
      )
    assertEquals(
      mapOf(("media" to "db-0") to "FailedAttachVolume: volume is attached to another node", ("media" to "db-1") to "BackOff"),
      lastPodWarnings(events),
    )
  }
}
