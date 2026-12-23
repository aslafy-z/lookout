package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkloadEventsTest {
  private fun set(uid: String, owner: String) = Json.parseToJsonElement("""{"metadata":{"uid":"$uid","ownerReferences":[{"kind":"Deployment","name":"web","uid":"$owner"}]}}""").jsonObject

  private fun pod(uid: String) = KubeClient.json.decodeFromString(KubePod.serializer(), """{"metadata":{"name":"web-1","namespace":"shop","uid":"$uid"}}""")

  @Test
  fun aWorkloadIsToldByItselfItsPodsAndTheSetsItOwns() {
    assertEquals(setOf("web", "pod-1", "set-1"), madeUids("web", listOf(pod("pod-1")), listOf(set("set-1", "web"), set("set-2", "another"))))
    // An object read without its uid matches no event rather than those that name no uid.
    assertEquals(emptySet<String>(), madeUids("", listOf(pod("")), emptyList()))
  }
}
