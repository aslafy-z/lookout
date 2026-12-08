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

  private val opened = mutableListOf<ExecTarget>()

  private fun debug() = DebugContainers(WriteGate { readOnly }, { target, _ -> opened += target }) { KubeDebug(server.url("").toString().trimEnd('/'), OkHttpClient()) }

  @Test
  fun addingGoesToTheTargetsPodNextToItsContainer() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = false, proof = freshProof())
    assertEquals("/api/v1/namespaces/shell/pods/pause/ephemeralcontainers?fieldManager=lookout", server.takeRequest().target)
    assertEquals(KubeDebug.patch("lookout-debug-ab12c", "busybox:stable", "pause"), sent.body)
  }

  @Test
  fun aReadOnlyClusterRefusesTheAddAndItsDryRunBeforeAnythingIsSent() = runTest {
    readOnly = true
    assertTrue(runCatching { debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = true, proof = null) }.exceptionOrNull() is ReadOnlyException)
    assertTrue(runCatching { debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = false, proof = freshProof()) }.exceptionOrNull() is ReadOnlyException)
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

  @Test
  fun aContainerIsAddedOnlyWithAFreshProofAndOpensItsShellWindow() = runTest {
    assertTrue(runCatching { debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = false, proof = null) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(0, server.requestCount)
    val used = freshProof()
    server.enqueue(MockResponse(body = "{}"))
    debug().add(target, "lookout-debug-ab12c", "busybox:stable", dryRun = false, proof = used)
    assertEquals(listOf(target.copy(container = "lookout-debug-ab12c")), opened)
    assertTrue(runCatching { debug().add(target, "lookout-debug-ab12d", "busybox:stable", dryRun = false, proof = used) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(1, server.requestCount)
  }
}
