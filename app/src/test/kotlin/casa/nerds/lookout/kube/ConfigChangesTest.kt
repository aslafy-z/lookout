package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ConfigMaps and Secrets that changed since the containers of an app read them. */
class ConfigChangesTest {
  private var now = Instant.parse("2026-12-24T12:00:00Z")
  private val changes = ConfigChanges { now }

  private val spec =
    Json.decodeFromString(
      JsonObject.serializer(),
      """{"containers":[
           {"name":"app","envFrom":[{"configMapRef":{"name":"web"}}],"env":[{"name":"P","valueFrom":{"secretKeyRef":{"name":"db","key":"p"}}}],"volumeMounts":[{"name":"conf","mountPath":"/etc/web"}]},
           {"name":"proxy","volumeMounts":[{"name":"one","mountPath":"/etc/proxy.conf","subPath":"proxy.conf"}]}],
         "volumes":[{"name":"conf","configMap":{"name":"files"}},{"name":"one","configMap":{"name":"proxy"}}]}""",
    )

  private fun pod(name: String, vararg started: Pair<String, String?>) =
    KubePod(
      metadata = PodMeta(name = name, namespace = "shop"),
      status = PodStatus(phase = "Running", containerStatuses = started.map { (container, at) -> ContainerStatus(name = container, state = ContainerState(running = at?.let { StateRunning(it) })) }),
    )

  /** A server whose objects changed at the time given by their path. */
  private fun server(vararg changed: Pair<String, String>) =
    FakeServer().apply {
      dispatcher = { r ->
        val at = changed.toMap()[r.url.encodedPath.removePrefix("/api/v1/namespaces/shop/")]
        if (at == null) MockResponse.Builder().code(403).body("""{"kind":"Status","code":403,"message":"forbidden"}""").build()
        else MockResponse.Builder().body("""{"metadata":{"managedFields":[{"manager":"helm","time":"$at","fieldsV1":{"f:data":{"f:a":{}}}}]}}""").build()
      }
    }

  private fun since(server: FakeServer, vararg pods: KubePod) = runBlocking { changes.since(KubeClient(server.url("").toString().trimEnd('/'), server.client), spec, "shop", pods.toList()) }

  private val config = Ref("ConfigMap", "shop", "web")
  private val old = "2026-12-24T08:00:00Z"
  private val fresh = "2026-12-24T11:00:00Z"

  @Test
  fun whatAContainerReadAsItStartedIsToldOnceItChanges() {
    val server = server("configmaps/web" to "2026-12-24T10:00:00Z", "secrets/db" to "2026-12-24T07:00:00Z", "configmaps/files" to "2026-12-24T10:00:00Z", "configmaps/proxy" to "2026-12-24T10:00:00Z")
    // `files` is a whole volume: the kubelet writes the change in it.
    assertEquals(setOf(config, Ref("ConfigMap", "shop", "proxy")), since(server, pod("web-1", "app" to old, "proxy" to old)))
    assertEquals("the volume is not asked for", 3, server.requestCount)
  }

  @Test
  fun eachContainerCountsFromItsOwnStart() {
    val server = server("configmaps/web" to "2026-12-24T10:00:00Z", "configmaps/proxy" to "2026-12-24T10:00:00Z")
    assertEquals(setOf(config), since(server, pod("web-1", "app" to old, "proxy" to fresh)))
    assertEquals("one pod of two started before", setOf(config), since(server, pod("web-1", "app" to fresh, "proxy" to fresh), pod("web-2", "app" to old, "proxy" to fresh)))
    assertEquals(emptySet<Ref>(), since(server, pod("web-1", "app" to fresh, "proxy" to fresh)))
  }

  @Test
  fun nothingIsAskedWithoutAContainerThatRuns() {
    val server = server("configmaps/web" to "2026-12-24T10:00:00Z")
    assertEquals(emptySet<Ref>(), since(server, pod("web-1", "app" to null)))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun aChangeStaysToldWhenItIsNoLongerRead() {
    val pod = pod("web-1", "app" to old)
    assertEquals(setOf(config), since(server("configmaps/web" to "2026-12-24T10:00:00Z"), pod))
    now = now.plusSeconds(61)
    assertEquals(setOf(config), since(server(), pod))
  }

  @Test
  fun oneThatIsLateIsNotWaitedForAtEachReadOfThePage() {
    val asked = CountDownLatch(2)
    val answer = CountDownLatch(1)
    val server =
      FakeServer().apply {
        dispatcher = {
          asked.countDown()
          answer.await(10, TimeUnit.SECONDS)
          MockResponse(code = 403, body = "{}")
        }
      }
    val hurried = ConfigChanges(patience = 50) { now }
    fun read() = runBlocking { hurried.since(KubeClient(server.url("").toString().trimEnd('/'), server.client), spec, "shop", listOf(pod("web-1", "app" to old))) }
    assertEquals(emptySet<Ref>(), read())
    assertTrue("the ConfigMap and the Secret", asked.await(10, TimeUnit.SECONDS))
    assertEquals(emptySet<Ref>(), read())
    assertEquals(2, server.requestCount)
    answer.countDown()
  }

  @Test
  fun eachIsReadOnceAMinuteAndOneThatIsRefusedToo() {
    val server = server("configmaps/web" to "2026-12-24T10:00:00Z")
    val pod = pod("web-1", "app" to old)
    assertEquals(setOf(config), since(server, pod))
    assertEquals(setOf(config), since(server, pod))
    assertEquals("the ConfigMap and the Secret", 2, server.requestCount)
    now = now.plusSeconds(61)
    assertEquals(setOf(config), since(server, pod))
    assertEquals(4, server.requestCount)
  }
}
