package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.text.en
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ObjectServicesTest {
  private val list =
    Json.parseToJsonElement(
      """
      {"items":[
        {"metadata":{"name":"web"},"spec":{"selector":{"app":"web"}}},
        {"metadata":{"name":"web-canary"},"spec":{"selector":{"app":"web","track":"canary"}}},
        {"metadata":{"name":"db"},"spec":{"selector":{"app":"db"}}},
        {"metadata":{"name":"external"},"spec":{}}
      ]}
      """
    ) as JsonObject

  @Test
  fun linksTheServicesWhoseSelectorThePodLabelsSatisfy() {
    val links = ObjectViewModel.services(list, "media", mapOf("app" to "web", "pod-template-hash" to "abc"))
    assertEquals(listOf("web"), links.map { it.name })
    assertEquals(ObjectKey("Service", "media", "web"), links.single().target)
    assertEquals("svc", links.single().label.en())
  }

  @Test
  fun aServiceWithoutSelectorMatchesNoPod() {
    assertEquals(listOf("web", "web-canary"), ObjectViewModel.services(list, "media", mapOf("app" to "web", "track" to "canary")).map { it.name })
  }

  @Test
  fun nothingToLinkWithoutLabelsNamespaceOrList() {
    assertEquals(emptyList<Link>(), ObjectViewModel.services(list, "media", emptyMap()))
    assertEquals(emptyList<Link>(), ObjectViewModel.services(list, null, mapOf("app" to "web")))
    assertEquals(emptyList<Link>(), ObjectViewModel.services(null, "media", mapOf("app" to "web")))
  }
}
