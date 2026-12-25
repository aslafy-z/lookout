package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.text.English
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class FormWordsTest {
  private val group = "rbac.authorization.k8s.io"
  private val role = ResourceType("Role", group, "v1", "roles", namespaced = true)
  private val clusterRole = ResourceType("ClusterRole", group, "v1", "clusterroles", namespaced = false)
  private val kinds =
    listOf(ResourceTypes.forKind("Pod")!!, ResourceTypes.forKind("Deployment")!!, ResourceTypes.forKind("Node")!!, ResourceType("Certificate", "cert-manager.io", "v1", "certificates", namespaced = true))
      .map { ApiKind(it, it.kind.lowercase(), emptyList()) }

  private fun rule(key: String) = Field(listOf("rules", "[0]", key), key, ValueType.LIST)

  private fun offered(key: String, type: ResourceType = role) = FormNames.words(type, rule(key), kinds)

  @Test
  fun aRoleOffersWhatTheClusterServesInANamespace() {
    val resources = listOf("deployments", "deployments/scale", "pods", "pods/log", "pods/exec", "pods/portforward", "certificates")
    assertEquals(resources, offered("resources").map { it.text })
    assertEquals(listOf("nodes"), offered("resources", clusterRole).map { it.text } - resources)
    assertEquals(listOf("\"\"" to "core", "apps" to "", "cert-manager.io" to ""), offered("apiGroups").map { it.text to it.about })
    assertEquals("get", offered("verbs").first().text)
    assertEquals("the names of objects are typed", emptyList<Offer>(), offered("resourceNames"))
  }

  @Test
  fun theWordBeingTypedNarrowsWhatIsNotListedYet() {
    val verbs = offered("verbs")
    fun left(text: String) = FormWords.matching(verbs, text).map { it.text }
    assertEquals(FormWords.VERBS, left(""))
    assertEquals(listOf("list"), left("get, li"))
    assertEquals(FormWords.VERBS - "get", left("get"))
    assertEquals(FormWords.VERBS - "get", left("get, "))
    // A word whole at the end puts first those that go on from it.
    assertEquals(listOf("pods/log", "pods/exec", "pods/portforward", "deployments"), FormWords.matching(offered("resources"), "pods").map { it.text }.take(4))
  }

  @Test
  fun aPickGoesAfterTheWordsListedAndAddsItsGroup() {
    val resources = offered("resources")
    val typed = mutableMapOf<String, String>()
    fun pick(word: String) {
      val field = rule("resources")
      val put = FormWords.added(resources.first { it.text == word }, resources, typed[field.id].orEmpty()) { typed["rules.[0].$it"].orEmpty() }
      typed += FormNames.picked(field, put, listOf(field, rule("apiGroups"))).first
    }
    pick("pods")
    pick("pods/log")
    assertEquals(mapOf("rules.[0].resources" to "pods, pods/log", "rules.[0].apiGroups" to "\"\""), typed)
    typed["rules.[0].resources"] = "pods, pods/log, dep"
    pick("deployments")
    assertEquals(mapOf("rules.[0].resources" to "pods, pods/log, deployments", "rules.[0].apiGroups" to "\"\", apps"), typed)
  }

  @Test
  fun aRoleAsksForItsFirstRule() {
    val schema = GZIPInputStream(File("src/main/assets/demo/schemas/openapi/apis__rbac.authorization.k8s.io__v1.json.gz").inputStream()).bufferedReader().use { it.readText() }
    val document = KubeClient.json.parseToJsonElement(schema).jsonObject
    fun body(type: ResourceType) = SchemaSkeleton.fromOpenApi(document, group, "v1", type.kind)!!
    val fields = CreateForm.of(role, body(role))
    assertEquals(listOf("name", "resources", "verbs", "apiGroups"), fields.map { it.label })
    assertEquals("a rule about paths names no resource", listOf("resources", "apiGroups"), CreateForm.of(clusterRole, body(clusterRole)).filter { it.optional }.map { it.label })
    val typed = mapOf("metadata.name" to "reader", "rules.[0].resources" to "pods, pods/log", "rules.[0].verbs" to "get, list", "rules.[0].apiGroups" to "\"\"")
    val text = CreateForm.text(role, "shop", body(role), fields, typed, English::of).text
    val made = (YamlCreate.read(text, ApiCatalog(listOf(ApiKind(role, "role", emptyList()))), "shop") as CreateRead.Ok).objects.single().obj
    assertEquals(KubeClient.json.parseToJsonElement("""[{"apiGroups":[""],"resources":["pods","pods/log"],"verbs":["get","list"]}]"""), made["rules"])
  }
}
