package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class VolumesLeftTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun volume(name: String, phase: String = "Released", policy: String = "Delete", at: String? = "2026-12-21T12:00:00Z", message: String? = null): String {
    val dated = at?.let { ""","lastPhaseTransitionTime":"$it"""" }.orEmpty()
    val said = message?.let { ""","message":"$it"""" }.orEmpty()
    return """{"metadata":{"name":"$name"},"spec":{"persistentVolumeReclaimPolicy":"$policy","claimRef":{"namespace":"shop","name":"data-$name"}},"status":{"phase":"$phase"$dated$said}}"""
  }

  private fun json(text: String) = KubeClient.json.parseToJsonElement(text) as JsonObject

  private fun left(name: String, since: String = "2026-12-21T12:00:00Z", said: String? = null) = AttentionItem.VolumeLeft(name, "shop", "data-$name", since, said)

  @Test
  fun onlyAVolumeWhoseStorageWasToGoLongAgoIsLeft() {
    fun of(vararg volumes: String) = VolumesLeft.of(volumes.map(::json), mapOf("b" to "VolumeFailedDelete: busy"), now)
    assertEquals(listOf(left("b", "2026-12-20T12:00:00Z", "VolumeFailedDelete: busy"), left("a")), of(volume("a"), volume("b", at = "2026-12-20T12:00:00Z")))
    assertEquals(listOf(left("b", said = "no such pool")), of(volume("b", phase = "Failed", message = "no such pool")))
    assertEquals("kept on purpose", emptyList<Any>(), of(volume("a", policy = "Retain")))
    assertEquals(emptyList<Any>(), of(volume("a", phase = "Bound")))
    assertEquals("on its way", emptyList<Any>(), of(volume("a", at = "2026-12-24T11:55:00Z")))
    assertEquals("not dated", emptyList<Any>(), of(volume("a", at = null)))
    fun setToDelete(at: String) = volume("a").replace("""{"name":"a"}""", """{"name":"a","managedFields":[{"time":"$at","fieldsV1":{"f:spec":{"f:persistentVolumeReclaimPolicy":{}}}}]}""")
    assertEquals("kept until five minutes ago", emptyList<Any>(), of(setToDelete("2026-12-24T11:55:00Z")))
    assertEquals(listOf(left("a")), of(setToDelete("2026-12-24T11:00:00Z")))
  }

  @Test
  fun theVolumesToLookAtAreThoseTheTableSaysAreLeft() {
    val table =
      """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Capacity"},{"name":"Reclaim Policy"},{"name":"Status"}],"rows":[{"cells":["a","1Gi","Delete","Released"]},{"cells":["b","1Gi","Retain","Released"]},{"cells":["c","1Gi","Delete","Bound"]},{"cells":["d","1Gi","Delete","Failed"]}]}"""
    assertEquals(listOf("a", "d"), VolumesLeft.suspected(json(table)))
    assertEquals(listOf("a"), VolumesLeft.suspected(json("""{"items":[${volume("a")},${volume("b", policy = "Retain")}]}""")))
  }

  @Test
  fun theEventsAreReadOnlyForAVolumeLeft() = runBlocking {
    val asked = CopyOnWriteArrayList<String>()
    var rows = """{"cells":["a","Delete","Bound"]}"""
    var code = 200
    val server = FakeServer()
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      asked += path.substringAfterLast('/')
      when {
        code != 200 -> MockResponse(code = code, body = """{"kind":"Status","code":$code}""")
        path == "/api/v1/persistentvolumes" -> MockResponse(body = """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Reclaim Policy"},{"name":"Status"}],"rows":[$rows]}""")
        path == "/api/v1/persistentvolumes/a" -> MockResponse(body = volume("a"))
        path == "/api/v1/namespaces/default/events" ->
          MockResponse(body = """{"items":[{"metadata":{"name":"e"},"type":"Warning","reason":"VolumeFailedDelete","message":"has snapshots","involvedObject":{"kind":"PersistentVolume","name":"a","apiVersion":"v1"}}]}""")
        else -> MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound"}""")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    assertEquals(emptyList<Any>(), VolumesLeft.read(kube, now))
    assertEquals(listOf("persistentvolumes"), asked)
    rows = """{"cells":["a","Delete","Released"]},{"cells":["gone","Delete","Released"]}"""
    assertEquals(listOf(left("a", said = "VolumeFailedDelete: has snapshots")), VolumesLeft.read(kube, now))
    code = 403
    assertEquals(emptyList<Any>(), VolumesLeft.read(kube, now))
    code = 500
    assertEquals(500, runCatching { VolumesLeft.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
  }
}
