package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeDebug
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DebugContainersTest {

  private val server = MockWebServer()
  private var readOnly = false
  private val target = ExecTarget("shell", "pause", "pause")

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun debug() = DebugContainers(WriteGate { readOnly }) { KubeDebug(server.url("").toString().trimEnd('/'), OkHttpClient()) }

  @Test
  fun addingGoesToTheTargetsPodNextToItsContainer() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = false)
    assertEquals("/api/v1/namespaces/shell/pods/pause/ephemeralcontainers?fieldManager=lookout", server.takeRequest().target)
    assertEquals(KubeDebug.patch("lookout-debug-ab12c", "busybox:stable", "pause"), sent.body)
  }

  @Test
  fun aReadOnlyClusterRefusesTheAddAndItsDryRunBeforeAnythingIsSent() = runTest {
    readOnly = true
    assertTrue(runCatching { debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = true) }.exceptionOrNull() is ReadOnlyException)
    assertTrue(runCatching { debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = false) }.exceptionOrNull() is ReadOnlyException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun theRunningDebugContainerOfTheTargetIsLookedUpInItsPod() = runTest {
    server.enqueue(
      MockResponse(
        body =
          """{"spec":{"ephemeralContainers":[{"name":"lookout-debug-ab12c","targetContainerName":"pause"}]},""" +
            """"status":{"ephemeralContainerStatuses":[{"name":"lookout-debug-ab12c","state":{"running":{}}}]}}"""
      )
    )
    server.enqueue(MockResponse(body = """{"spec":{},"status":{}}"""))
    assertEquals("lookout-debug-ab12c", debug().running(target))
    assertNull(debug().running(target))
    assertEquals("/api/v1/namespaces/shell/pods/pause", server.takeRequest().target)
  }
}
