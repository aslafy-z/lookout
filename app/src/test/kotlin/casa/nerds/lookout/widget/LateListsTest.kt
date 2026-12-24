package casa.nerds.lookout.widget

import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FetchQueue
import casa.nerds.lookout.data.ShellWindow
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.store.FakePrefs
import casa.nerds.lookout.store.Kept
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.raw
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** A background read of a cluster that answers some lists in time and others late, as on a slow link. */
class LateListsTest {
  private class Unkept<T> : Kept<T> {
    override suspend fun read(cluster: String): T? = null

    override suspend fun keep(cluster: String, value: T) = Unit
  }

  /** Whether the list at a path is held back until the test ends. */
  @Volatile private var late: (String) -> Boolean = { false }
  private val end = CountDownLatch(1)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  private val server =
    FakeServer().apply {
      dispatcher = { r ->
        val path = r.url.encodedPath
        if (r.method == "GET" && late(path)) end.await()
        when {
          // What the credentials may read is not told: each list is tried.
          r.method != "GET" -> MockResponse(code = 404, body = "{}")
          path == NODES -> MockResponse(body = """{"items":[{"metadata":{"name":"w1"},"status":{"conditions":[{"type":"Ready","status":"True"}]}}]}""")
          path == PODS ->
            MockResponse(
              body =
                """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[{"cells":["web-1","1/1","Running",0,"10.0.0.5","w1"],"object":{"metadata":{"name":"web-1","namespace":"shop"}}}]}"""
            )
          else -> MockResponse(body = """{"metadata":{},"items":[],"columnDefinitions":[],"rows":[]}""")
        }
      }
    }

  private val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  private val data =
    ClusterData(
      scope,
      FetchQueue(),
      "lab",
      eventSnapshots = Unkept(),
      helmSnapshots = Unkept(),
      integrations = Integrations(FakePrefs(), FakePrefs()),
      connect = { client },
      talosContext = { null },
      readOnly = { true },
      shells = ShellWindow { 0L },
    )

  @After
  fun letGo() {
    end.countDown()
    scope.cancel()
  }

  @Test
  fun aFirstReadKeepsTheNodesAndPodsWhenTheRestIsLate() {
    runBlocking { data.refresh(data.nodes, data.pods) }
    late = { it != NODES && it != PODS }
    val argo = Integration(IntegrationKind.ARGO_CD, raw("argocd"))
    val reads = runBlocking { NowRefresh.reads(data, listOf(argo) to emptySet(), WAIT) }
    assertEquals(listOf("w1"), reads.nodes.map { it.metadata.name })
    assertEquals(listOf("web-1"), reads.pods.map { it.metadata.name })
    assertEquals(CoreList.entries.toSet(), reads.unread)
    assertEquals(setOf(IntegrationKind.ARGO_CD), reads.failed)
    assertEquals(null, reads.admission)
    assertEquals(emptySet<Any>(), reads.watches.keys)
  }

  @Test
  fun onlyTheListThatIsLateIsLeftOut() {
    val whole = runBlocking { NowRefresh.reads(data, null to emptySet()) }
    assertEquals(emptySet<CoreList>(), whole.unread)
    late = { it.endsWith("/events") }
    val reads = runBlocking { NowRefresh.reads(data, null to emptySet(), WAIT) }
    assertEquals(setOf(CoreList.WARNINGS), reads.unread)
    assertEquals(whole.nodes, reads.nodes)
    assertEquals(whole.pods, reads.pods)
  }

  @Test
  fun aClusterWhoseNodesAreLateDidNotAnswer() {
    late = { it == NODES }
    val _ = assertThrows(TimeoutCancellationException::class.java) { runBlocking { val _ = NowRefresh.reads(data, null to emptySet(), 300) } }
  }

  private companion object {
    const val NODES = "/api/v1/nodes"
    const val PODS = "/api/v1/pods"

    /** Milliseconds a read waits: ample for answers that come from the test's own process. */
    const val WAIT = 3_000L
  }
}
