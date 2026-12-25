package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodFailureTest {
  private val ended = StateTerminated("Error", 1, startedAt = "2026-12-07T16:37:10Z", finishedAt = "2026-12-07T16:37:13Z")

  private fun pod(vararg statuses: ContainerStatus, init: List<ContainerStatus> = emptyList()) =
    KubePod(PodMeta(name = "web-1", namespace = "media"), PodSpec(containers = statuses.map { ContainerSpec(it.name) }, initContainers = init.map { ContainerSpec(it.name) }), PodStatus(phase = "Running", containerStatuses = statuses.toList(), initContainerStatuses = init))

  private fun crashLoop(backOff: String, last: StateTerminated = ended) =
    ContainerStatus(
      "app",
      restartCount = 6,
      state = ContainerState(waiting = StateWaiting("CrashLoopBackOff", "back-off $backOff restarting failed container=app pod=web-1_media(a36b77d5)")),
      lastState = ContainerState(terminated = last),
    )

  @Test
  fun aRunKilledForMemorySaysTheLimitItHad() {
    val killed = crashLoop("5m0s", ended.copy(reason = "OOMKilled", exitCode = 137))
    fun told(limits: Map<String, String>, whole: Map<String, String> = emptyMap()): String? {
      val spec = PodSpec(containers = listOf(ContainerSpec("app", resources = ResourceBounds(limits = limits))), resources = ResourceBounds(limits = whole))
      return PodFailure.of(pod(killed).copy(spec = spec)).memory?.en()
    }
    assertEquals("Killed for memory · limit 512Mi", told(mapOf("memory" to "512Mi")))
    assertEquals("Killed for memory · limit 1Gi", told(mapOf("memory" to "1073741824")))
    assertEquals("the pod's own", "Killed for memory · limit 2Gi", told(emptyMap(), whole = mapOf("memory" to "2Gi")))
    assertEquals("Killed for memory · no limit set", told(mapOf("cpu" to "1")))
    assertNull(PodFailure.of(pod(crashLoop("5m0s"))).memory)
    // Its log is not read for a cause: the kernel kills without a word.
    assertFalse(PodTrouble.logTells(pod(killed)))
    assertEquals("Killed for memory · no limit set", PodTrouble.cause(pod(killed), "listening on :8080")?.en())
    assertTrue(PodTrouble.logTells(pod(crashLoop("5m0s"))))
    assertEquals("boom", PodTrouble.cause(pod(crashLoop("5m0s")), "boom")?.en())
    assertEquals("Its image is for another processor, or its script lacks a #! line: exec /app: exec format error", PodTrouble.cause(pod(crashLoop("5m0s")), "exec /app: exec format error")?.en())
  }

  @Test
  fun aCrashLoopSaysHowItsLastRunEndedAndWhenItIsTriedAgain() {
    val failure = PodFailure.of(pod(crashLoop("5m0s")))
    assertEquals(EndedRun(1, null, Duration.ofSeconds(3)), failure.run)
    assertEquals(Instant.parse("2026-12-07T16:42:13Z"), failure.retryAt)
    assertNull(failure.said)
    assertTrue(failure.hasLog)
  }

  @Test
  fun everyBackOffTheKubeletWritesIsRead() {
    val waits = mapOf("10s" to 10L, "20s" to 20L, "1m20s" to 80L, "2m40s" to 160L, "5m0s" to 300L, "1h0m0s" to 3600L)
    val end = Instant.parse("2026-12-07T16:37:13Z")
    for ((text, seconds) in waits) assertEquals(text, end.plusSeconds(seconds), PodFailure.of(pod(crashLoop(text))).retryAt)
  }

  @Test
  fun aBackOffLookoutCannotReadPromisesNoTry() {
    assertNull(PodFailure.of(pod(crashLoop("soon"))).retryAt)
    assertNull(PodFailure.of(pod(crashLoop("5m0s", ended.copy(finishedAt = null)))).retryAt)
  }

  @Test
  fun aReasonThatSaysMoreThanTheCodeIsKept() {
    val killed = ended.copy(reason = "OOMKilled", exitCode = 137, finishedAt = "2026-12-07T16:49:10Z")
    assertEquals(EndedRun(137, "OOMKilled", Duration.ofMinutes(12)), PodFailure.of(pod(crashLoop("5m0s", killed))).run)
  }

  @Test
  fun aRunTheKubeletLostTrackOfHasNoLength() {
    val lost = StateTerminated("ContainerStatusUnknown", 137, startedAt = "1970-01-01T00:00:00Z", finishedAt = "1970-01-01T00:00:00Z")
    assertEquals(EndedRun(137, "ContainerStatusUnknown", null), PodFailure.of(pod(crashLoop("5m0s", lost))).run)
    assertNull(PodFailure.of(pod(crashLoop("5m0s", ended.copy(startedAt = null)))).run?.lasted)
  }

  @Test
  fun aContainerBetweenItsCrashAndTheBackOffTellsTheRunThatJustEnded() {
    val failure = PodFailure.of(pod(ContainerStatus("app", restartCount = 5, state = ContainerState(terminated = ended.copy(message = " no such device\n")), lastState = ContainerState(terminated = ended.copy(exitCode = 2)))))
    assertEquals(1, failure.run?.exitCode)
    assertEquals("no such device", failure.said)
    assertNull(failure.retryAt)
  }

  @Test
  fun anImageThatCannotBePulledSaysTheKubeletsWordsAndHasNoLog() {
    val failure = PodFailure.of(pod(ContainerStatus("app", state = ContainerState(waiting = StateWaiting("ImagePullBackOff", "Back-off pulling image \"ghcr.io/acme/api:v2\"")))))
    assertEquals(PodFailure(run = null, retryAt = null, said = "Back-off pulling image \"ghcr.io/acme/api:v2\"", hasLog = false), failure)
  }

  @Test
  fun theContainerTheLogOpensOnIsTheOneTold() {
    val sidecar = ContainerStatus("proxy", ready = true, restartCount = 40, state = ContainerState(running = StateRunning()), lastState = ContainerState(terminated = ended.copy(exitCode = 9)))
    assertEquals(1, PodFailure.of(pod(sidecar, crashLoop("5m0s"))).run?.exitCode)
    val waiting = ContainerStatus("app", state = ContainerState(waiting = StateWaiting("PodInitializing")))
    assertEquals(1, PodFailure.of(pod(waiting, init = listOf(crashLoop("5m0s").copy(name = "migrate")))).run?.exitCode)
  }

  @Test
  fun aLineOfThePodTableSaysNothingItDoesNotKnow() {
    val crash = KubePod(status = PodStatus(containerStatuses = listOf(ContainerStatus(restartCount = 6, state = ContainerState(waiting = StateWaiting("CrashLoopBackOff"))))))
    assertEquals(PodFailure(null, null, null, hasLog = true), PodFailure.of(crash))
    val image = KubePod(status = PodStatus(containerStatuses = listOf(ContainerStatus(state = ContainerState(waiting = StateWaiting("ImagePullBackOff"))))))
    assertFalse(PodFailure.of(image).hasLog)
  }
}
