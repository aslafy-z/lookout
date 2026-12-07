package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.WatchEvent
import casa.nerds.lookout.text.raw
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkloadWatchTest {

  private fun obj(name: String, version: Int) = Json.parseToJsonElement("""{"metadata":{"name":"$name","resourceVersion":"$version"}}""").jsonObject

  @Test
  fun eventsFoldIntoTheWorkloadAndItsReplicaSets() {
    val start = WorkloadLive(obj("web", 1), mapOf("web-a" to obj("web-a", 1)))
    val after =
      start.fold(
        listOf(
          WorkloadEvent(WatchEvent.Added(obj("web-b", 2)), replicaSet = true),
          WorkloadEvent(WatchEvent.Modified(obj("web", 3))),
          WorkloadEvent(WatchEvent.Modified(obj("web-a", 4)), replicaSet = true),
          WorkloadEvent(WatchEvent.Bookmark("5")),
          WorkloadEvent(WatchEvent.Modified(obj("web-b", 6)), replicaSet = true),
        )
      )
    assertEquals(obj("web", 3), after.obj)
    assertEquals(mapOf("web-a" to obj("web-a", 4), "web-b" to obj("web-b", 6)), after.replicaSets)
  }

  @Test
  fun deletionsTakeAReplicaSetOrTheWorkloadAway() {
    val start = WorkloadLive(obj("web", 1), mapOf("web-a" to obj("web-a", 1)))
    assertEquals(emptyMap<String, JsonObject>(), start.fold(listOf(WorkloadEvent(WatchEvent.Deleted(obj("web-a", 2)), replicaSet = true))).replicaSets)
    assertNull(start.fold(listOf(WorkloadEvent(WatchEvent.Deleted(obj("web", 2))))).obj)
  }

  @Test
  fun anErrorOfTheWatchEndsIt() {
    val error = runCatching { WorkloadLive(obj("web", 1)).fold(listOf(WorkloadEvent(WatchEvent.Error(410, raw("too old resource version"))))) }.exceptionOrNull()
    assertTrue(error is KubeApiException)
    assertEquals(410, (error as KubeApiException).code)
  }
}
