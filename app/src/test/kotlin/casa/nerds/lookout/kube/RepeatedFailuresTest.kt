package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A container that fails now and then, and runs in between. */
class RepeatedFailuresTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  /** A pod whose container runs since its last failure, [ago], after a run of [ran]. */
  private fun pod(name: String = "web-7d9f-a", restarts: Int = 11, ran: Duration = Duration.ofMinutes(40), ago: Duration = Duration.ofMinutes(12), reason: String = "OOMKilled", code: Int = 137, app: String = "web", dated: Boolean = true, lived: Duration = Duration.ofHours(7), beside: ContainerStatus? = null): KubePod {
    val ended = now.minus(ago)
    val before = StateTerminated(reason, code, startedAt = if (dated) ended.minus(ran).toString() else null, finishedAt = if (dated) ended.toString() else null)
    val status = ContainerStatus("app", ready = true, restartCount = restarts, state = ContainerState(running = StateRunning(ended.toString())), lastState = ContainerState(terminated = before))
    return KubePod(meta(name, app), PodSpec(nodeName = "n1", containers = listOf(ContainerSpec(name = "app", resources = ResourceBounds(limits = mapOf("memory" to "512Mi"))))), PodStatus(phase = "Running", startTime = now.minus(lived).toString(), containerStatuses = listOfNotNull(beside, status)))
  }

  private fun meta(name: String, app: String = "web") =
    PodMeta(name = name, namespace = "shop", uid = "uid-$name", labels = mapOf("pod-template-hash" to "7d9f"), ownerReferences = listOf(OwnerReference("ReplicaSet", "$app-7d9f", controller = true)))

  private fun listed(vararg pods: KubePod) = Attention.items(pods.toList(), emptyList(), now)

  @Test
  fun aContainerThatFailsEveryHourIsListedWhileItRuns() {
    val item = listed(pod()).single() as AttentionItem.RestartsAgain
    assertEquals(WorkloadRef("Deployment", "shop", "web"), item.workload)
    assertEquals(Severity.WARN to 11, item.severity to item.restarts)
    assertEquals("Restarted 11 times · last 12 min ago\nKilled for memory · limit 512Mi · Ran 40 min", RepeatedFailures.said(item, now).en())
    assertEquals("Exit 1 after 40 min", (listed(pod(reason = "Error", code = 1)).single() as AttentionItem.RestartsAgain).why.en())
  }

  @Test
  fun oneThatMendedOrFailsRarelyIsNot() {
    assertEquals("twice as long as before without a failure", emptyList<AttentionItem>(), listed(pod(ago = Duration.ofMinutes(81))))
    assertEquals("two failures may be an accident", emptyList<AttentionItem>(), listed(pod(restarts = 2)))
    assertEquals("days between two", emptyList<AttentionItem>(), listed(pod(ran = Duration.ofHours(30))))
    assertEquals("it waited for another at its start", emptyList<AttentionItem>(), listed(pod(ran = Duration.ofSeconds(20), ago = Duration.ofMinutes(12))))
    assertEquals("a run that ends well starts again by design", emptyList<AttentionItem>(), listed(pod(reason = "Completed", code = 0)))
    assertEquals("without dates", emptyList<AttentionItem>(), listed(pod(dated = false)))
  }

  @Test
  fun aMachineThatRestartedOrAStartThatWaitedIsNoRepeat() {
    assertEquals("containerd dates the end of what its machine stopped", emptyList<AttentionItem>(), listed(pod(ran = Duration.ofHours(3), reason = "Unknown", code = 255)))
    assertEquals(emptyList<AttentionItem>(), listed(pod(ran = Duration.ofHours(3), reason = "ContainerStatusUnknown")))
    assertEquals("two failures as it started, then one after 3 h", emptyList<AttentionItem>(), listed(pod(restarts = 3, ran = Duration.ofHours(3), lived = Duration.ofMinutes(200))))
    assertEquals("the second after 3 h", 1, listed(pod(restarts = 4, ran = Duration.ofHours(3), lived = Duration.ofMinutes(400))).size)
    assertEquals("three in 200 days", emptyList<AttentionItem>(), listed(pod(restarts = 3, lived = Duration.ofDays(200))))
  }

  @Test
  fun aWorkloadIsOneItemAndACrashLoopSaysItAlone() {
    val item = listed(pod("a", restarts = 4, ago = Duration.ofMinutes(50)), pod("b", restarts = 5)).single() as AttentionItem.RestartsAgain
    assertEquals(listOf("a", "b") to 9, item.pods to item.restarts)
    assertEquals(now.minus(Duration.ofMinutes(12)).toString(), item.last)
    val loops = KubePod(meta("c"), PodSpec(nodeName = "n1"), PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("app", restartCount = 9, state = ContainerState(waiting = StateWaiting("CrashLoopBackOff"))))))
    assertEquals(listOf(ReasonClass.FAILING), listed(pod(), loops).map { it.id.reasonClass })
  }

  private fun line(restarts: Int, ago: Duration, ready: Int = 1, status: String = "Running") = PodSummary("shop", "web-7d9f-a", "n1", status, ready, 1, restarts, lastRestart = ago, meta = meta("web-7d9f-a")).asPod()

  @Test
  fun onlyALineThatMayTellOneIsReadWhole() {
    fun read(line: KubePod) = Attention.troubled(listOf(line)).isNotEmpty()
    assertEquals(true, read(line(11, Duration.ofMinutes(40))))
    assertEquals(false, read(line(2, Duration.ofMinutes(40))))
    assertEquals(false, read(line(11, Duration.ofHours(20))))
    assertEquals("a line alone tells nothing", emptyList<AttentionItem>(), listed(line(11, Duration.ofMinutes(40))))
  }

  @Test
  fun itIsNoCrashLoopRightAfterARestart() {
    val whole = pod(ago = Duration.ofMinutes(2))
    val line = line(11, Duration.ofMinutes(2))
    assertEquals("CrashLoopBackOff", line.problem)
    assertEquals(listOf(whole), Attention.withDetails(listOf(line), mapOf(("web-7d9f-a" to "shop") to whole)))
    // The next line stands on what was read, until it counts one more restart or stops being ready.
    assertEquals(listOf(whole), Attention.withTimesOf(listOf(line), listOf(whole)))
    val more = line(12, Duration.ofSeconds(5))
    assertEquals(listOf(more), Attention.withTimesOf(listOf(more), listOf(whole)))
    val stopped = line(11, Duration.ofMinutes(40), ready = 0, status = "CrashLoopBackOff")
    assertEquals(listOf(stopped), Attention.withTimesOf(listOf(stopped), listOf(whole)))
  }

  @Test
  fun aCrashLoopBesideItKeepsItsLine() {
    fun beside(ago: Duration): ContainerStatus {
      val ended = now.minus(ago)
      return ContainerStatus("sync", ready = true, restartCount = 9, state = ContainerState(running = StateRunning(ended.toString())), lastState = ContainerState(terminated = StateTerminated("Error", 1, startedAt = ended.minusSeconds(4).toString(), finishedAt = ended.toString())))
    }
    val line = line(11, Duration.ofMinutes(1))
    fun read(ago: Duration) = Attention.withDetails(listOf(line), mapOf(("web-7d9f-a" to "shop") to pod(beside = beside(ago))), now).single()
    assertEquals("CrashLoopBackOff", read(Duration.ofMinutes(1)).problem)
    assertNull("it failed as the pod started", read(Duration.ofHours(5)).problem)
  }

  @Test
  fun aPodAskedToGoIsReadFromItsLine() {
    val going = line(11, Duration.ofMinutes(40)).let { it.copy(metadata = it.metadata.copy(deletionTimestamp = "2026-12-24T12:00:30Z")) }
    assertEquals(listOf(going), Attention.withTimesOf(listOf(going), listOf(pod(ago = Duration.ofMinutes(40))), now))
  }

  @Test
  fun thePageOfTheWorkloadAndOfThePodSayIt() {
    val said = ObjectStates.pod(pod(), emptyList(), now)
    assertEquals(PageHealth.WARN, said.health)
    assertEquals("Restarted 11 times · last 12 min ago\nKilled for memory · limit 512Mi · Ran 40 min", said.problem!!.en())
    assertNull(ObjectStates.pod(pod(ago = Duration.ofHours(2)), emptyList(), now).problem)
  }

  @Test
  fun theRunThatCrashedIsTheOneToRead() {
    val old = pod("web-7d9f-b", reason = "Error", code = 1, ago = Duration.ofMinutes(30))
    val last = pod(reason = "Error", code = 1)
    assertEquals(CrashedRun(last, "app"), RepeatedFailures.crashed(listOf(old, last), now))
    assertEquals(CrashedRun(last, "app"), ObjectStates.lasting(listOf(old, last), null, emptyList(), now)?.crashed)
    assertEquals(CrashedRun(last, "app"), ObjectStates.pod(last, emptyList(), now).crashed)
    assertNull("no log says that memory ran out", RepeatedFailures.crashed(listOf(old, pod()), now))
    assertNull("mended since", ObjectStates.pod(pod(reason = "Error", code = 1, ago = Duration.ofHours(2)), emptyList(), now).crashed)
  }
}
