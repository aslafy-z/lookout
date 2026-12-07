package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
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
    assertEquals(listOf("Image", "CPU", "Memory", "Ports"), app.spec.more.map { it.first.en() })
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

  @Test
  fun aStatusWithoutASpecStillHasItsRow() {
    val bare = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)
    val rows = KindPages.podContainers(JsonObject(emptyMap()), bare)
    assertEquals(listOf("migrate", "logs", "app"), rows.map { it.spec.title })
    assertEquals("ghcr.io/acme/app:1.2", rows.last().spec.detail?.en())
  }
}
