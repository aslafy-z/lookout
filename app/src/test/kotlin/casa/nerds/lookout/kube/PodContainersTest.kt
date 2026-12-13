package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodContainersTest {

  private val json = Json { ignoreUnknownKeys = true }

  private val raw =
    json.parseToJsonElement(
      """
      {"kind": "Pod", "metadata": {"name": "app-0", "namespace": "media"},
       "spec": {
         "initContainers": [
           {"name": "migrate", "image": "docker.io/library/postgres:17"},
           {"name": "logs", "image": "fluent/fluent-bit:4.1", "restartPolicy": "Always"}
         ],
         "containers": [
           {"name": "app", "image": "ghcr.io/acme/app:1.2", "ports": [{"containerPort": 8080, "name": "http"}],
            "resources": {"requests": {"cpu": "100m", "memory": "128Mi"}, "limits": {"memory": "256Mi"}}}
         ]
       },
       "status": {
         "initContainerStatuses": [
           {"name": "migrate", "ready": false, "restartCount": 0, "image": "postgres:17", "state": {"terminated": {"reason": "Completed", "exitCode": 0}}},
           {"name": "logs", "ready": true, "restartCount": 0, "image": "fluent/fluent-bit:4.1", "state": {"running": {}}}
         ],
         "containerStatuses": [
           {"name": "app", "ready": false, "restartCount": 3, "image": "ghcr.io/acme/app:1.2",
            "state": {"waiting": {"reason": "CrashLoopBackOff"}}, "lastState": {"terminated": {"reason": "OOMKilled", "exitCode": 137}}}
         ]
       }}
      """
    ) as JsonObject

  private val pod = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)

  @Test
  fun initContainersAndSidecarsComeFirstEachWithItsStatus() {
    val rows = KindPages.podContainers(raw, pod)
    assertEquals(listOf("migrate", "logs", "app"), rows.map { it.spec.title })
    assertEquals(listOf("migrate", "logs", "app"), rows.map { it.status?.name })
    assertEquals("init · postgres:17", rows[0].spec.detail?.en())
    assertEquals("sidecar · fluent/fluent-bit:4.1", rows[1].spec.detail?.en())
  }

  @Test
  fun theStateIsTheReasonOrWhatTheContainerDoes() {
    val (migrate, logs, app) = KindPages.podContainers(raw, pod)
    assertEquals("Completed", migrate.state.en())
    assertEquals("Running", logs.state.en())
    assertEquals("CrashLoopBackOff", app.state.en())
    assertTrue(migrate.status!!.completed)
  }

  @Test
  fun whatTheSpecSaysFoldsUnderTheRow() {
    val app = KindPages.podContainers(raw, pod).last()
    assertEquals(listOf("Image", "Ports"), app.spec.more.map { it.first.en() })
    assertEquals("CPU 100m, no limit · memory 128Mi–256Mi", app.spec.resources?.en())
    assertEquals("ghcr.io/acme/app:1.2", app.spec.more.first().second.en())
  }

  @Test
  fun aContainerTheKubeletHasNotReportedYetHasNoStatus() {
    val starting = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw).copy(status = PodStatus(phase = "Pending"))
    val rows = KindPages.podContainers(raw, starting)
    assertEquals(3, rows.size)
    assertNull(rows.last().status)
    assertEquals("Waiting", rows.last().state.en())
  }

  /**
   * A pod asked to go at 10:00:00 with 30 s to stop, whose container ended at [finishedAt] with
   * exit code 137. Once the container stopped, the kubelet deleted the pod again with no grace,
   * as it does: its deletion timestamp reads 10:00:32.
   */
  private fun deleted(finishedAt: String?, deleting: Boolean = true, restartPolicy: String = "Always"): Pair<JsonObject, KubePod> {
    val meta = if (deleting) "\"deletionTimestamp\": \"2026-12-07T10:00:32Z\", \"deletionGracePeriodSeconds\": 0" else "\"uid\": \"u\""
    val end = finishedAt?.let { ", \"finishedAt\": \"$it\"" }.orEmpty()
    val obj =
      json.parseToJsonElement(
        """
        {"kind": "Pod", "metadata": {"name": "sleeper", "namespace": "default", $meta},
         "spec": {"restartPolicy": "$restartPolicy", "containers": [{"name": "busybox", "image": "busybox:1.36"}]},
         "status": {"phase": "Running", "containerStatuses": [
           {"name": "busybox", "ready": false, "restartCount": 0, "image": "busybox:1.36", "state": {"terminated": {"reason": "Error", "exitCode": 137$end}}}
         ]}}
        """
      ) as JsonObject
    return obj to KubeClient.json.decodeFromJsonElement(KubePod.serializer(), obj)
  }

  @Test
  fun aContainerStoppedByItsPodsDeletionIsNotAFailure() {
    val (obj, pod) = deleted("2026-12-07T10:00:31Z")
    val c = KindPages.podContainers(obj, pod).single()
    assertTrue(c.stopped)
    assertFalse(c.failing)
    assertEquals("Stopped", c.state.en())
  }

  @Test
  fun aContainerThatEndsWithoutATimeOnAPodAskedToGoWasStoppedByIt() {
    val (obj, pod) = deleted(null)
    assertTrue(KindPages.podContainers(obj, pod).single().stopped)
  }

  @Test
  fun aContainerOfAPodThatNeverRestartsStoppedByTheDeletionIsNotAFailure() {
    val (obj, pod) = deleted("2026-12-07T10:00:30Z", restartPolicy = "Never")
    assertTrue(KindPages.podContainers(obj, pod).single().stopped)
  }

  @Test
  fun aContainerThatFailedBeforeItsPodWasAskedToGoStillFails() {
    val (obj, pod) = deleted("2026-12-07T09:50:00Z", restartPolicy = "Never")
    val c = KindPages.podContainers(obj, pod).single()
    assertFalse(c.stopped)
    assertTrue(c.failing)
    assertEquals("Error", c.state.en())
  }

  @Test
  fun aContainerThatCompletedOnAPodAskedToGoStaysCompleted() {
    val (obj, pod) = deleted("2026-12-07T10:00:31Z")
    val completed = pod.copy(status = pod.status.copy(containerStatuses = pod.status.containerStatuses.map { it.copy(state = ContainerState(terminated = StateTerminated(reason = "Completed", exitCode = 0))) }))
    val c = KindPages.podContainers(obj, completed).single()
    assertFalse(c.stopped)
    assertEquals("Completed", c.state.en())
  }

  @Test
  fun aContainerThatEndsInErrorOnAPodNotAskedToGoFails() {
    val (obj, pod) = deleted("2026-12-07T10:00:31Z", deleting = false)
    val c = KindPages.podContainers(obj, pod).single()
    assertFalse(c.stopped)
    assertTrue(c.failing)
  }

  @Test
  fun aStatusWithoutASpecStillHasItsRow() {
    val bare = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)
    val rows = KindPages.podContainers(JsonObject(emptyMap()), bare)
    assertEquals(listOf("migrate", "logs", "app"), rows.map { it.spec.title })
    assertEquals("ghcr.io/acme/app:1.2", rows.last().spec.detail?.en())
  }
}
