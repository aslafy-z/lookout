package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.LogStore
import casa.nerds.lookout.integrations.LogSubject
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A pod of several containers answers each one's lines by name, as the API server does. */
class DemoApiContainersTest {

  private val now = Instant.parse("2026-12-07T10:00:00Z")
  private val kube = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(DemoData.parse(DATA), clock = { now }) })

  private suspend fun log(pod: String, container: String?, previous: Boolean = false) = kube.logs("monitoring", pod, container, previous, tailLines = 10).trim().lines()

  private suspend fun refusal(pod: String, container: String?, previous: Boolean = false): KubeApiException = runCatching { log(pod, container, previous) }.exceptionOrNull() as KubeApiException

  @Test
  fun servesEachContainersOwnLines() = runBlocking {
    assertEquals(listOf("grafana is ready"), log("grafana-1", "grafana").map { it.substringAfter(' ') })
    assertEquals(listOf("watching dashboards"), log("grafana-1", "sc-dashboard").map { it.substringAfter(' ') })
    assertEquals(listOf("shipping logs"), log("grafana-1", "log-shipper").map { it.substringAfter(' ') })
    assertEquals(listOf("copied the plugins", "done"), log("grafana-1", "init-plugins").map { it.substringAfter(' ') })
  }

  @Test
  fun servesTheRunBeforeOfTheContainerThatRestartedOnly() = runBlocking {
    assertEquals(listOf("no database yet"), log("grafana-1", "grafana", previous = true).map { it.substringAfter(' ') })
    val none = refusal("grafana-1", "sc-dashboard", previous = true)
    assertEquals(400, none.code)
    assertEquals("previous terminated container \"sc-dashboard\" in pod \"grafana-1\" not found", none.message)
  }

  @Test
  fun refusesALogWithoutAContainerWhenThePodHasSeveral() = runBlocking {
    val refused = refusal("grafana-1", null)
    assertEquals(400, refused.code)
    assertEquals("a container name must be specified for pod grafana-1, choose one of: [sc-dashboard grafana] or one of the init containers: [log-shipper init-plugins]", refused.message)
  }

  @Test
  fun aSidecarLeavesThePodsOneRegularContainerAsTheDefault() = runBlocking {
    assertEquals(listOf("tunnel up"), log("cloudflared-1", null).map { it.substringAfter(' ') })
  }

  @Test
  fun refusesAContainerThePodDoesNotHave() = runBlocking {
    val refused = refusal("grafana-1", "nginx")
    assertEquals(400, refused.code)
    assertEquals("container nginx is not valid for pod grafana-1", refused.message)
  }

  @Test
  fun theLogStoreKeepsEachContainersLinesApart() = runBlocking {
    val store = LogStore(kube, Integration(IntegrationKind.VICTORIA_LOGS, raw(""), ServiceRef("logging", "vlsingle-lookout", 9428)))
    val day = now.minus(Duration.ofDays(1))
    val all = store.page(LogSubject("Pod", "monitoring", "grafana-1"), day, now)
    assertEquals(setOf("sc-dashboard", "grafana", "log-shipper", "init-plugins"), all.map { it.container }.toSet())
    assertEquals(listOf("grafana is ready", "no database yet"), store.page(LogSubject("Pod", "monitoring", "grafana-1", "grafana"), day, now).map { it.text })
    assertTrue(store.page(LogSubject("Pod", "monitoring", "grafana-1", "sc-datasources"), day, now).isEmpty())
  }

  private companion object {
    val DATA =
      """
      {
        "capturedAt": "2026-12-07T10:00:00Z",
        "lists": {
          "v1/pods": [
            {"apiVersion": "v1", "kind": "Pod", "metadata": {"name": "grafana-1", "namespace": "monitoring", "annotations": {"kubectl.kubernetes.io/default-container": "grafana"}},
             "spec": {"nodeName": "worker-1",
               "initContainers": [{"name": "log-shipper", "image": "fluent-bit", "restartPolicy": "Always"}, {"name": "init-plugins", "image": "busybox"}],
               "containers": [{"name": "sc-dashboard", "image": "k8s-sidecar"}, {"name": "grafana", "image": "grafana"}]},
             "status": {"phase": "Running",
               "initContainerStatuses": [{"name": "log-shipper", "ready": true, "restartCount": 0, "state": {"running": {}}},
                 {"name": "init-plugins", "ready": true, "restartCount": 0, "state": {"terminated": {"exitCode": 0, "reason": "Completed"}}}],
               "containerStatuses": [{"name": "grafana", "ready": true, "restartCount": 1, "lastState": {"terminated": {"exitCode": 1, "reason": "Error"}}},
                 {"name": "sc-dashboard", "ready": true, "restartCount": 0}]}},
            {"apiVersion": "v1", "kind": "Pod", "metadata": {"name": "cloudflared-1", "namespace": "monitoring"},
             "spec": {"initContainers": [{"name": "log-shipper", "image": "fluent-bit", "restartPolicy": "Always"}], "containers": [{"name": "cloudflared", "image": "cloudflared"}]},
             "status": {"phase": "Running"}}
          ],
          "v1/services": [{"apiVersion": "v1", "kind": "Service", "metadata": {"name": "vlsingle-lookout", "namespace": "logging"}, "spec": {"ports": [{"port": 9428}]}}]
        },
        "logs": {
          "monitoring/grafana-1/init-plugins": "2026-12-07T09:50:00.000000001Z copied the plugins\n2026-12-07T09:50:00.000000002Z done\n",
          "monitoring/grafana-1/log-shipper": "2026-12-07T09:50:01.000000001Z shipping logs\n",
          "monitoring/grafana-1/sc-dashboard": "2026-12-07T09:50:02.000000001Z watching dashboards\n",
          "monitoring/grafana-1/grafana/previous": "2026-12-07T09:50:02.000000001Z no database yet\n",
          "monitoring/grafana-1/grafana": "2026-12-07T09:50:06.000000001Z grafana is ready\n",
          "monitoring/cloudflared-1/cloudflared": "2026-12-07T09:51:00.000000001Z tunnel up\n",
          "monitoring/cloudflared-1/log-shipper": "2026-12-07T09:51:00.000000002Z shipping logs\n"
        }
      }
      """
  }
}
