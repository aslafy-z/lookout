package casa.nerds.lookout.kube

import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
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
    assertTrue(error is TxtException)
  }

  @Test
  fun sendsToAServiceTheRequestAsItIs() = runTest {
    server.enqueue(MockResponse(body = """{"silenceID":"abc"}"""))
    val path = "/api/v1/namespaces/monitoring/services/alertmanager-operated:9093/proxy/api/v2/silences"
    writes().toService(Sent("POST", path, """{"comment":"swap"}"""))
    val post = server.takeRequest()
    assertEquals("POST", post.method)
    assertEquals(path, post.target)
    assertEquals("application/json; charset=utf-8", post.headers["Content-Type"])
    assertEquals("""{"comment":"swap"}""", post.body!!.utf8())

    server.enqueue(MockResponse(body = ""))
    writes().toService(Sent("DELETE", "/api/v1/namespaces/monitoring/services/am:9093/proxy/api/v2/silence/abc", null))
    val delete = server.takeRequest()
    assertEquals("DELETE", delete.method)
    assertEquals("/api/v1/namespaces/monitoring/services/am:9093/proxy/api/v2/silence/abc", delete.target)
  }

  @Test
  fun tellsWhatTheServiceAnswered() = runTest {
    server.enqueue(MockResponse(code = 400, body = "\"silence invalid: at least one matcher must not match the empty string\"\n"))
    val error = runCatching { writes().toService(Sent("POST", "/api/v1/namespaces/m/services/am:9093/proxy/api/v2/silences", "{}")) }.exceptionOrNull() as KubeApiException
    assertEquals(400, error.code)
    assertTrue(error.message!!.contains("at least one matcher must not match the empty string"))
  }

  @Test
  fun surfacesForbidden() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","message":"deployments.apps is forbidden"}"""))
    val error = runCatching { writes().apply(WriteAction.Restart("Deployment", "a", "b"), dryRun = true) }.exceptionOrNull() as KubeApiException
    assertEquals("deployments.apps is forbidden", error.message)
  }

  private val editPath = "/apis/apps/v1/namespaces/web/deployments/shop"

  private fun shop(version: String, image: String) =
    """{"kind":"Deployment","metadata":{"name":"shop","resourceVersion":"$version"},"spec":{"template":{"spec":{"containers":[{"name":"web","image":"$image"}]}}}}"""

  private fun edit(edit: ObjectEdit) = WriteAction.Edit(editPath, "web", "shop", "41", edit)

  @Test
  fun anEditReadsTheObjectPatchesItAndDiffsTheAnswer() = runTest {
    server.enqueue(MockResponse(body = shop("41", "nginx:1.27")))
    server.enqueue(MockResponse(body = shop("41", "nginx:1.28")))
    val sent = writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = true)
    assertEquals("$editPath", server.takeRequest().target)
    val patch = server.takeRequest()
    assertEquals("PATCH", patch.method)
    assertEquals("$editPath?fieldManager=lookout&dryRun=All", patch.target)
    assertEquals("application/strategic-merge-patch+json; charset=utf-8", patch.headers["Content-Type"])
    assertEquals(sent.body, patch.body!!.utf8())
    assertEquals(
      listOf(DiffLine(DiffMark.REMOVED, "        image: \"nginx:1.27\""), DiffLine(DiffMark.ADDED, "        image: \"nginx:1.28\"")),
      sent.diff!!.filter { it.mark == DiffMark.REMOVED || it.mark == DiffMark.ADDED },
    )
  }

  @Test
  fun aLabelEditIsAMergePatch() = runTest {
    server.enqueue(MockResponse(body = shop("41", "nginx:1.27")))
    server.enqueue(MockResponse(body = shop("42", "nginx:1.27")))
    writes().apply(edit(ObjectEdit.Meta(annotation = false, "tier", "front")), dryRun = false)
    server.takeRequest()
    val patch = server.takeRequest()
    assertEquals("$editPath?fieldManager=lookout", patch.target)
    assertEquals("application/merge-patch+json; charset=utf-8", patch.headers["Content-Type"])
    assertEquals("""{"metadata":{"resourceVersion":"41","labels":{"tier":"front"}}}""", patch.body!!.utf8())
  }

  @Test
  fun anEditOfAnObjectThatMovedOnSendsNothing() = runTest {
    server.enqueue(MockResponse(body = shop("42", "nginx:1.27")))
    val error = runCatching { writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = true) }.exceptionOrNull()
    assertEquals(ObjectEdits.CONFLICT.en(), error!!.en())
    assertEquals(1, server.requestCount)
  }

  @Test
  fun aConflictTheServerFindsReadsTheSame() = runTest {
    server.enqueue(MockResponse(body = shop("41", "nginx:1.27")))
    server.enqueue(MockResponse(code = 409, body = """{"kind":"Status","message":"Operation cannot be fulfilled on deployments.apps \"shop\": the object has been modified; please apply your changes to the latest version and try again"}"""))
    val error = runCatching { writes().apply(edit(ObjectEdit.Image("web", "nginx:1.28")), dryRun = false) }.exceptionOrNull()
    assertEquals(ObjectEdits.CONFLICT.en(), error!!.en())
  }
}
