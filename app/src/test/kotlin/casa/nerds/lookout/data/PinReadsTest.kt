package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.testing.FakeServer
import java.io.IOException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class PinReadsTest {
  private val widget = ApiKind(ResourceType("Widget", "example.org", "v1", "widgets", namespaced = true), "widget", emptyList())

  private fun missing(name: String) = MockResponse.Builder().code(404).body("""{"kind":"Status","code":404,"reason":"NotFound","message":"\"$name\" not found","details":{"name":"$name"}}""").build()

  private fun gone(answers: Map<String, MockResponse>, vararg pins: ObjectKey, served: suspend () -> ApiCatalog = { ApiCatalog(listOf(widget)) }): Set<ObjectKey> = runBlocking {
    val server = FakeServer()
    server.dispatcher = { request -> answers[request.url.encodedPath] ?: MockResponse.Builder().body("""{"metadata":{"name":"there"}}""").build() }
    PinReads.gone(KubeClient(server.url("").toString().trimEnd('/'), server.client), pins.toList(), served)
  }

  @Test
  fun onlyAnObjectTheClusterSaysItLacksIsGone() {
    val there = ObjectKey("Deployment", "media", "immich")
    val deleted = ObjectKey("Secret", "media", "token")
    val custom = ObjectKey("Widget", "media", "w1", "example.org")
    val answers = mapOf("/api/v1/namespaces/media/secrets/token" to missing("token"), "/apis/example.org/v1/namespaces/media/widgets/w1" to missing("w1"))
    assertEquals(setOf(deleted, custom), gone(answers, there, deleted, custom))
  }

  @Test
  fun anAnswerThatNamesNoObjectSaysNothing() {
    val refused = ObjectKey("Secret", "media", "token")
    val route = ObjectKey("Widget", "media", "w1", "example.org")
    val unknown = ObjectKey("Gadget", "media", "g1", "example.org")
    val answers =
      mapOf(
        "/api/v1/namespaces/media/secrets/token" to MockResponse.Builder().code(403).body("""{"kind":"Status","code":403,"message":"forbidden","details":{"name":"token"}}""").build(),
        // A version the cluster no longer serves.
        "/apis/example.org/v1/namespaces/media/widgets/w1" to MockResponse.Builder().code(404).body("404 page not found").build(),
      )
    assertEquals(emptySet<ObjectKey>(), gone(answers, refused, route, unknown))
  }

  @Test
  fun kindsThatCouldNotBeReadLeaveTheBuiltInOnesTold() {
    val deleted = ObjectKey("Pod", "media", "immich-1")
    val answers = mapOf("/api/v1/namespaces/media/pods/immich-1" to missing("immich-1"))
    assertEquals(setOf(deleted), gone(answers, deleted, ObjectKey("Widget", "media", "w1", "example.org")) { throw IOException("cut") })
  }
}
