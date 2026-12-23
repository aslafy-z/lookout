package casa.nerds.lookout.page

import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.MachineRank
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateWaiting
import casa.nerds.lookout.text.raw
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageHealthTest {

  private val now: Instant = Instant.parse("2026-12-10T12:00:00Z")

  @Test
  fun whatTheSourceTellsComesFirstThenAProblemThenWhatIsUnderWay() {
    assertEquals(PageHealth.WARN, PageHealth.of(PageHealth.WARN, raw("held by a finalizer"), underWay = true))
    assertEquals(PageHealth.FAIL, PageHealth.of(null, raw("CrashLoopBackOff"), underWay = true))
    assertEquals(PageHealth.PENDING, PageHealth.of(null, null, underWay = true))
    assertEquals("a machine has the glyph of its row", PageHealth.WARN, PageHealth.machine(null, MachineRank.LOOK))
    assertEquals(PageHealth.FAIL, PageHealth.machine(PageHealth.WARN, MachineRank.DOWN))
    assertEquals(PageHealth.FAIL, PageHealth.machine(PageHealth.FAIL, MachineRank.LOOK))
    assertEquals(null, PageHealth.machine(null, MachineRank.FINE))
    // As expected has no glyph.
    assertNull(PageHealth.of(null, null))
  }

  @Test
  fun aNameCarriesTheStateOfItsObjectAndACriticalAlertMakesItBroken() {
    for (health in PageHealth.entries + null) {
      assertEquals(health, PageHealth.beside(health, critical = false))
      assertEquals(PageHealth.FAIL, PageHealth.beside(health, critical = true))
    }
  }

  @Test
  fun anObjectBeingDeletedIsUnderWayUntilFinalizersHoldItPastItsGrace() {
    assertEquals(PageHealth.PENDING, PageHealth.deletion(now.minusSeconds(60), held = true, now))
    assertEquals(PageHealth.WARN, PageHealth.deletion(now.minusSeconds(3600), held = true, now))
    assertEquals(PageHealth.PENDING, PageHealth.deletion(now.minusSeconds(3600), held = false, now))
  }

  private fun pod(phase: String, ready: Boolean, waiting: String? = null, deleted: String? = null) =
    KubePod(
      metadata = PodMeta(name = "web-0", namespace = "shop", deletionTimestamp = deleted, deletionGracePeriodSeconds = 30),
      spec = PodSpec(nodeName = "worker-1"),
      status = PodStatus(phase = phase, containerStatuses = listOf(ContainerStatus(name = "main", ready = ready, state = ContainerState(waiting = waiting?.let { StateWaiting(it) }, running = if (waiting == null && phase == "Running") StateRunning() else null)))),
    )

  @Test
  fun aPodIsUnderWayWhileItStartsOrGoes() {
    assertEquals(true, PageHealth.underWay(pod("Pending", ready = false, waiting = "ContainerCreating"), now))
    assertEquals(true, PageHealth.underWay(pod("Running", ready = false), now))
    assertEquals(true, PageHealth.underWay(pod("Running", ready = true, deleted = "2026-12-10T11:59:50Z"), now))
    assertEquals(false, PageHealth.underWay(pod("Running", ready = true), now))
    // A pod that ran to its end is settled: none of its containers is ready, as expected.
    assertEquals(false, PageHealth.underWay(pod("Succeeded", ready = false), now))
  }
}
