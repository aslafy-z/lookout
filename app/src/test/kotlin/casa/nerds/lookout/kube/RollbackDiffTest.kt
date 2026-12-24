package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the check of a roll back shows that it changes. */
class RollbackDiffTest {
  private val server = FakeServer()

  private fun template(level: String) = """"template":{"metadata":{"labels":{"app":"web"}},"spec":{"containers":[{"name":"web","image":"nginx:1","env":[{"name":"LOG_LEVEL","value":"$level"}]}]}}"""

  private fun workload(kind: String, level: String, version: String) =
    """{"apiVersion":"apps/v1","kind":"$kind","metadata":{"name":"web","namespace":"shop","uid":"w-1","resourceVersion":"$version"},"spec":{"replicas":4,${template(level)}}}"""

  private suspend fun check(kind: String, holder: String, kept: String, dryRun: Boolean = true): Sent {
    server.dispatcher = { r ->
      val path = r.url.encodedPath
      when {
        path.endsWith("/$holder") -> MockResponse(body = kept)
        path.endsWith("/limitranges") || path.endsWith("/resourcequotas") -> MockResponse(body = """{"items":[]}""")
        r.method == "PATCH" -> MockResponse(body = workload(kind, "info", "8"))
        else -> MockResponse(body = workload(kind, "debug", "7"))
      }
    }
    return KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(WriteAction.Rollback("shop", "web", holder, 2, emptyList(), 1, emptyList(), kind = kind), dryRun)
  }

  private val replicaSet =
    """{"metadata":{"name":"web-1","namespace":"shop","annotations":{"deployment.kubernetes.io/revision":"1"},"ownerReferences":[{"uid":"w-1"}]},"spec":{${template("info")}}}"""

  private fun changed(sent: Sent) = sent.diff?.filter { it.mark == DiffMark.REMOVED || it.mark == DiffMark.ADDED }?.map { it.mark to it.text.trim() }

  private val back = listOf(DiffMark.REMOVED to "value: debug", DiffMark.ADDED to "value: info")

  @Test
  fun theCheckOfADeploymentShowsWhatEachFieldWasAndWillBe() = runTest { assertEquals(back, changed(check("Deployment", "web-1", replicaSet))) }

  @Test
  fun soDoesThatOfAWorkloadKeptByControllerRevisions() = runTest {
    val revision = """{"metadata":{"name":"web-b","namespace":"shop","ownerReferences":[{"uid":"w-1"}]},"revision":1,"data":{"spec":{${template("info")}}}}"""
    assertEquals(back, changed(check("StatefulSet", "web-b", revision)))
    assertEquals(back, changed(check("DaemonSet", "web-b", revision)))
  }

  @Test
  fun theChangeItselfIsDoneWithoutOne() = runTest { assertNull(check("Deployment", "web-1", replicaSet, dryRun = false).diff) }
}
