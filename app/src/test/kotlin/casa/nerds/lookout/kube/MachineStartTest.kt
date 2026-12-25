package casa.nerds.lookout.kube

import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When a machine last started, and what a restart leaves of the containers it cut off. */
class MachineStartTest {
  private val now = Instant.parse("2026-12-25T10:00:00Z")
  private val made = Instant.parse("2026-11-01T08:00:00Z")

  private fun told(startTime: String?) =
    MachineStart.of(KubeClient.json.decodeFromString(StatsSummary.serializer(), """{"node":{"nodeName":"w1"${startTime?.let { ""","startTime":"$it"""" }.orEmpty()}},"pods":[]}"""))

  @Test
  fun aKubeletTellsWhenItsMachineStarted() {
    assertEquals(Instant.parse("2026-12-25T07:00:00Z"), told("2026-12-25T07:00:00Z"))
    assertNull("it could not read it", told("0001-01-01T00:00:00Z"))
    assertNull(told(null))
  }

  @Test
  fun aRestartIsNewsForADay() {
    fun restarted(at: String, made: Instant? = this.made) = MachineStart.restarted(Instant.parse(at), made, now)?.toString()
    assertEquals("2026-12-25T07:00:00Z", restarted("2026-12-25T07:00:00Z"))
    assertNull("two days ago", restarted("2026-12-23T07:00:00Z"))
    assertNull("a machine added today started for the first time", restarted("2026-12-25T07:00:00Z", Instant.parse("2026-12-25T07:02:00Z")))
    assertNull("its Node was not read", restarted("2026-12-25T07:00:00Z", null))
    assertNull(MachineStart.restarted(null, made, now))
  }

  @Test
  fun theLaterOfTwoReadsCounts() {
    val before = Instant.parse("2026-12-01T07:00:00Z")
    assertEquals(now, MachineStart.latest(before, now))
    assertEquals(now, MachineStart.latest(now, null))
    assertNull(MachineStart.latest(null, null))
  }

  @Test
  fun theRowOfAMachineThatRestartedSaysSo() {
    val node = KubeNode(NodeMeta("w1", creationTimestamp = made.toString()), status = NodeStatus(conditions = listOf(NodeCondition("Ready", "True", "2026-12-25T07:01:00Z"))))
    fun found(started: String?) = Fleet.withFindings(Fleet.machines(listOf(node), now).map { it.copy(started = instant(started)) }, null, now).first.single().findings
    assertEquals(listOf(FleetFinding.Restarted("w1", Instant.parse("2026-12-25T07:00:00Z"))), found("2026-12-25T07:00:00Z"))
    assertEquals("Restarted 3 h ago", found("2026-12-25T07:00:00Z").single().line(now).en())
    assertEquals(emptyList<FleetFinding>(), found("2026-12-20T07:00:00Z"))
    assertEquals(emptyList<FleetFinding>(), found(null))
  }

  private fun last(reason: String?, code: Int, finishedAt: String?) = PodTrouble.lastRun(StateTerminated(reason, code, finishedAt = finishedAt), now).en()

  @Test
  fun theLastRunOfAContainerSaysHowItEndedAndWhen() {
    val at = "2026-12-25T07:00:00Z"
    assertEquals("Last run ended 3 h ago: Error, exit code 1", last("Error", 1, at))
    assertEquals("Last run ended 3 h ago: Error, exit code 139 (segmentation fault)", last(null, 139, at))
    assertEquals("Last run ended 3 h ago: OOMKilled, exit code 137", last("OOMKilled", 137, at))
    assertEquals("Last run ended 3 h ago: Completed, exit code 0", last(null, 0, at))
    assertEquals("not dated", "Last run ended: Error, exit code 1", last("Error", 1, null))
    assertEquals("the kubelet lost track of it", "Last run ended: ContainerStatusUnknown, exit code 137", last("ContainerStatusUnknown", 137, "1970-01-01T00:00:00Z"))
  }

  @Test
  fun aRunLostWithItsMachineWasCutOff() {
    assertEquals("Last run cut off 3 h ago: its machine or its container runtime restarted", last("Unknown", 255, "2026-12-25T07:00:00Z"))
    assertEquals("Last run cut off: its machine or its container runtime restarted", last("Unknown", 255, null))
    assertEquals("Cut off after 1 h", PodTrouble.ended(EndedRun(255, "Unknown", Duration.ofHours(1))).en())
  }
}
