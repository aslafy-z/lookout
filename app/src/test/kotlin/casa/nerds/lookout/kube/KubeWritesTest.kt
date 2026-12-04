package casa.nerds.lookout.kube

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KubeWritesTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun writes() = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient())

  @Test
  fun restartPatchesThePodTemplateAndCanDryRun() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Restart("Deployment", "media", "jellyfin"), dryRun = true)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/apis/apps/v1/namespaces/media/deployments/jellyfin?fieldManager=lookout&dryRun=All", r.target)
    assertEquals("application/strategic-merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertTrue(r.body!!.utf8().contains("kubectl.kubernetes.io/restartedAt"))
  }

  @Test
  fun scaleUsesTheScaleSubresource() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.Scale("StatefulSet", "db", "pg", from = 1, to = 3), dryRun = false)
    val r = server.takeRequest()
    assertEquals("/apis/apps/v1/namespaces/db/statefulsets/pg/scale?fieldManager=lookout", r.target)
    assertEquals("""{"spec":{"replicas":3}}""", r.body!!.utf8())
  }

  @Test
  fun deletesOnePod() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    writes().apply(WriteAction.DeletePod("media", "p-1"), dryRun = false)
    val r = server.takeRequest()
    assertEquals("DELETE", r.method)
    assertEquals("/api/v1/namespaces/media/pods/p-1?fieldManager=lookout", r.target)
  }

  @Test
  fun refusesKindsWithoutRollouts() = runTest {
    val error = runCatching { writes().apply(WriteAction.Restart("Job", "x", "y"), dryRun = true) }.exceptionOrNull()
    assertTrue(error is IllegalArgumentException)
  }

  @Test
  fun surfacesForbidden() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","message":"deployments.apps is forbidden"}"""))
    val error = runCatching { writes().apply(WriteAction.Restart("Deployment", "a", "b"), dryRun = true) }.exceptionOrNull() as KubeApiException
    assertEquals("deployments.apps is forbidden", error.message)
  }
}
