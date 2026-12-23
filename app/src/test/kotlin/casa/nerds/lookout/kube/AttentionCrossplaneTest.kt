package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Crossplane
import casa.nerds.lookout.integrations.CrossplaneLists
import casa.nerds.lookout.integrations.CrossplaneModule
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionCrossplaneTest {
  private val now = Instant.parse("2026-12-22T12:00:00Z")
  private val hours = "2026-12-22T09:00:00Z"
  private val seconds = "2026-12-22T11:59:00Z"
  private val website = ResourceType("Website", "platform.example.com", "v1", "websites", true)

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun condition(type: String, status: String, since: String, reason: String = "", message: String = "") = """{"type":"$type","status":"$status","reason":"$reason","message":"$message","lastTransitionTime":"$since"}"""

  private fun composite(name: String, vararg conditions: String, annotations: String = "{}") =
    json("""{"metadata":{"name":"$name","namespace":"platform","annotations":$annotations},"spec":{"crossplane":{}},"status":{"conditions":[${conditions.joinToString()}]}}""")

  private fun provider(name: String, healthy: String, since: String) = json("""{"metadata":{"name":"$name"},"status":{"conditions":[${condition("Installed", "True", hours)},${condition("Healthy", healthy, since, "UnhealthyPackageRevision")}]}}""")

  private fun items(composites: List<JsonObject> = emptyList(), providers: List<JsonObject> = emptyList()) =
    CrossplaneModule.problems(CrossplaneLists(listOf("Provider" to providers), listOf(website to composites)), now)

  @Test
  fun aCompositeThatWaitsForLongIsTold() {
    val synced = condition("Synced", "True", hours)
    val found =
      items(
        listOf(
          composite("fine", synced, condition("Ready", "True", hours)),
          composite("new", synced, condition("Ready", "False", seconds, "Creating", "Unready resources: media")),
          composite("blog", synced, condition("Ready", "False", hours, "Creating", "Unready resources: media")),
          composite("retried", condition("Synced", "False", seconds, "ReconcileError", "conflict"), condition("Ready", "True", hours)),
          composite("wiki", condition("Synced", "False", hours, "ReconcileError", "no key"), condition("Ready", "False", hours, "Creating")),
        )
      )
    assertEquals(listOf("blog" to "Unready resources: media", "wiki" to "ReconcileError: no key"), found.map { it.name to it.message.en() })
    assertEquals(listOf(Severity.FAIL, Severity.FAIL), found.map { it.severity })
    assertEquals("platform.example.com", found.first().group)
  }

  @Test
  fun aPauseIsToldAfterADay() {
    fun paused(since: String) = items(listOf(composite("docs", condition("Synced", "False", since, "ReconcilePaused"), annotations = """{"crossplane.io/paused":"true"}""")))
    assertEquals(emptyList<AttentionItem>(), paused(hours))
    val told = paused("2026-12-18T12:00:00Z").single()
    assertEquals("Paused for 4 d", told.message.en())
    assertEquals(Severity.WARN, told.severity)
  }

  @Test
  fun aManagedResourceNoCompositeMadeIsToldWithoutWhatItHolds() {
    val type = ResourceType(Crossplane.OBJECT, Crossplane.OBJECTS, "v1alpha1", "objects", true)
    fun wrapper(name: String, ready: String, annotations: String = "{}") =
      Crossplane.stateOf(
        json(
          """{"metadata":{"name":"$name","namespace":"platform","annotations":$annotations},"spec":{"forProvider":{"manifest":{"kind":"Secret","stringData":{"key":"hidden"}}}},
          "status":{"atProvider":{"manifest":{"data":{"key":"hidden"}}},"conditions":[${condition("Synced", "True", hours)},$ready]}}"""
        )
      )
    val broken = wrapper("token", condition("Ready", "False", hours, "Unavailable", "no such namespace"), """{"kubectl.kubernetes.io/last-applied-configuration":"hidden"}""")
    assertFalse("hidden" in broken.toString())
    val found = CrossplaneModule.problems(CrossplaneLists(emptyList(), emptyList(), listOf(type to listOf(broken, wrapper("fine", condition("Ready", "True", hours))))), now).single()
    assertEquals(listOf(Crossplane.OBJECT, Crossplane.OBJECTS, "platform", "token"), listOf(found.kind, found.group, found.namespace, found.name))
    assertEquals("Unavailable: no such namespace", found.message.en())
    assertEquals(Reason.FAILING, found.trouble)
    assertTrue(Crossplane.paused(wrapper("held", condition("Ready", "True", hours), """{"crossplane.io/paused":"true"}""")))
  }

  @Test
  fun aPackageThatIsNotHealthyComesFirst() {
    val broken = composite("blog", condition("Synced", "True", hours), condition("Ready", "False", hours, "Creating", "Unready resources: media"))
    val found = items(listOf(broken), listOf(provider("provider-aws-s3", "False", hours), provider("provider-new", "False", seconds), provider("provider-kubernetes", "True", hours)))
    assertEquals(listOf("provider-aws-s3", "blog"), found.map { it.name })
    assertEquals(Reason.PACKAGE, found.first().trouble)
  }

  @Test
  fun aDefinitionNamesTheKindToList() {
    fun xrd(scope: String) = json("""{"spec":{"group":"platform.example.com","names":{"kind":"Website","plural":"websites"},$scope"versions":[{"name":"v1beta1","served":true},{"name":"v1","served":true,"referenceable":true},{"name":"v0","served":false}]}}""")
    assertEquals(website, Crossplane.type(xrd(""""scope":"Namespaced",""")))
    assertEquals("before Crossplane 2 composites had no namespace", website.copy(namespaced = false), Crossplane.type(xrd("")))
    assertEquals(website.copy(namespaced = false), Crossplane.type(xrd(""""scope":"LegacyCluster",""")))
    assertNull(Crossplane.type(json("""{"spec":{"group":"x"}}""")))
  }
}
