package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeNodeShell
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.WriteAction
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NodeShellsTest {

  private val server = MockWebServer()
  private var readOnly = false

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun base() = server.url("").toString().trimEnd('/')

  private val opened = mutableListOf<ExecTarget>()

  private fun shells() = NodeShells(WriteGate { readOnly }, { target, _ -> opened += target }) { KubeNodeShell(base(), OkHttpClient()) }

  private fun writes() = KubeWrites(base(), OkHttpClient())

  private companion object {
    const val OWNED = """{"metadata":{"name":"lookout-node-worker-1-ab12c","uid":"u-1","labels":{"lookout.nerds.casa/node-shell":"true"}}}"""
    const val OWNED_BY_AN_OLDER_BUILD = """{"metadata":{"name":"lookout-node-worker-1-ab12c","uid":"u-2","labels":{"lookout.casa.nerds/node-shell":"true"}}}"""
  }

  @Test
  fun creatingSendsThePodOfTheNode() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = shells().create("default", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = false, proof = freshProof())
    assertEquals("/api/v1/namespaces/default/pods?fieldManager=lookout", server.takeRequest().target)
    assertEquals(KubeNodeShell.pod("lookout-node-worker-1-ab12c", "default", "worker-1", "busybox:stable"), sent.body)
  }

  @Test
  fun aReadOnlyClusterRefusesThePodAndItsDryRunBeforeAnythingIsSent() = runTest {
    readOnly = true
    assertTrue(runCatching { shells().create("default", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = true, proof = null) }.exceptionOrNull() is ReadOnlyException)
    assertTrue(runCatching { shells().create("default", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = false, proof = freshProof()) }.exceptionOrNull() is ReadOnlyException)
    assertEquals(0, server.requestCount)
  }

  @Test
  fun deletingReadsThePodThenDeletesThatOne() = runTest {
    server.enqueue(MockResponse(body = OWNED))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.DeleteNodeShell("default", "lookout-node-worker-1-ab12c"), dryRun = false)
    assertEquals("GET", server.takeRequest().method)
    val delete = server.takeRequest()
    assertEquals("DELETE", delete.method)
    assertEquals("/api/v1/namespaces/default/pods/lookout-node-worker-1-ab12c?fieldManager=lookout", delete.target)
    assertEquals("""{"apiVersion":"v1","kind":"DeleteOptions","preconditions":{"uid":"u-1"}}""", delete.body!!.utf8())
  }

  @Test
  fun theDryRunOfADeleteIsAskedForInItsOptionsAndShowsTheRequestThatDeletes() = runTest {
    server.enqueue(MockResponse(body = OWNED))
    server.enqueue(MockResponse(body = "{}"))
    val shown = writes().apply(WriteAction.DeleteNodeShell("default", "lookout-node-worker-1-ab12c"), dryRun = true)
    server.takeRequest()
    val delete = server.takeRequest()
    assertEquals("/api/v1/namespaces/default/pods/lookout-node-worker-1-ab12c?fieldManager=lookout&dryRun=All", delete.target)
    // With options in the body the API server ignores the query: without this the dry run deletes.
    assertEquals("""{"apiVersion":"v1","kind":"DeleteOptions","preconditions":{"uid":"u-1"},"dryRun":["All"]}""", delete.body!!.utf8())
    assertEquals("""{"apiVersion":"v1","kind":"DeleteOptions","preconditions":{"uid":"u-1"}}""", shown.body)
  }

  @Test
  fun aPodOfAnOlderBuildIsDeletedByItsUid() = runTest {
    server.enqueue(MockResponse(body = OWNED_BY_AN_OLDER_BUILD))
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.DeleteNodeShell("default", "lookout-node-worker-1-ab12c"), dryRun = false)
    server.takeRequest()
    assertEquals("""{"apiVersion":"v1","kind":"DeleteOptions","preconditions":{"uid":"u-2"}}""", server.takeRequest().body!!.utf8())
  }

  @Test
  fun aPodWithoutTheLabelIsNeverDeleted() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"name":"lookout-node-worker-1-ab12c","uid":"u-1","labels":{"app":"someone-elses"}}}"""))
    val error = runCatching { writes().apply(WriteAction.DeleteNodeShell("default", "lookout-node-worker-1-ab12c"), dryRun = false) }.exceptionOrNull()
    assertTrue(error is IllegalStateException)
    assertEquals(1, server.requestCount)
    assertEquals("GET", server.takeRequest().method)
  }

  @Test
  fun aPodIsCreatedOnlyWithAFreshProofAndOpensItsShellWindow() = runTest {
    assertTrue(runCatching { shells().create("default", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = false, proof = null) }.exceptionOrNull() is NotUnlockedException)
    val used = freshProof()
    server.enqueue(MockResponse(body = "{}"))
    shells().create("default", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = false, proof = used)
    assertEquals(listOf(ExecTarget("default", "lookout-node-worker-1-ab12c", KubeNodeShell.CONTAINER)), opened)
    assertTrue(runCatching { shells().create("default", "lookout-node-worker-1-ab12d", "worker-1", "busybox:stable", dryRun = false, proof = used) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun aRefusedPodOpensNoShellWindow() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"forbidden"}"""))
    assertTrue(runCatching { shells().create("default", "lookout-node-worker-1-ab12c", "worker-1", "busybox:stable", dryRun = false, proof = freshProof()) }.isFailure)
    assertTrue(opened.isEmpty())
  }
}
