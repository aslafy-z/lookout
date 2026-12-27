package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.page.PageHealth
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

class SecretSpreadsTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")
  private val exists = "external secret already exists in namespace"

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  /** A ClusterExternalSecret of a login to a registry, in the namespaces [reached] and not in the [failed] ones, each with why. */
  private fun spread(reached: List<String>, vararg failed: Pair<String, String>, created: String = "2026-12-01T00:00:00Z", conditions: String? = null): JsonObject {
    val ready = conditions ?: """{"type":"Ready","status":"${if (failed.isEmpty()) "True" else "False"}"}"""
    return json(
      """{"metadata":{"name":"registry","creationTimestamp":"$created"},
        "spec":{"externalSecretName":"registry-login","refreshTime":"1h","namespaceSelectors":[{"matchLabels":{"team":"web"}},{}],"namespaces":["shop"],
          "externalSecretSpec":{"secretStoreRef":{"kind":"ClusterSecretStore","name":"vault"}}},
        "status":{"externalSecretName":"registry-login","provisionedNamespaces":[${reached.joinToString { "\"$it\"" }}],
          "failedNamespaces":[${failed.joinToString { (namespace, why) -> """{"namespace":"$namespace","reason":"$why"}""" }}],"conditions":[$ready]}}"""
    )
  }

  private fun push(policy: String, vararg reached: String, stores: String = """{"kind":"ClusterSecretStore","name":"vault"}""", failed: String = "") =
    json("""{"apiVersion":"external-secrets.io/v1alpha1","metadata":{"name":"certs"},"spec":{"pushSecretSpec":{"deletionPolicy":"$policy","secretStoreRefs":[$stores]}},"status":{"provisionedNamespaces":[${reached.joinToString { "\"$it\"" }}],"failedNamespaces":[$failed]}}""")

  private fun page(obj: JsonObject) = SecretSpreads.page(obj, "ClusterExternalSecret", now)

  private fun said(obj: JsonObject) = SecretSpreads.trouble(obj, "ClusterExternalSecret", now)?.message?.en()

  private fun KindPage.rows() = rows.associate { (label, value) -> label.en() to value.en() }

  @Test
  fun thePageSaysWhatItMakesAndWhere() {
    val page = page(spread(listOf("blog", "shop")))
    assertEquals("In every namespace it picks", page.headline?.en())
    assertNull(page.health)
    assertEquals(listOf("2" to "namespaces"), page.stats.map { it.value.en() to it.label.en() })
    assertEquals(mapOf("Makes" to "ExternalSecret/registry-login", "Store" to "ClusterSecretStore/vault", "Picks" to "team=web · every namespace · shop", "Looks again" to "every 1h"), page.rows())
    assertEquals(listOf("blog" to Ref("ExternalSecret", "blog", "registry-login", "external-secrets.io"), "shop" to Ref("ExternalSecret", "shop", "registry-login", "external-secrets.io")), page.entries.map { it.title to it.target })
    assertEquals(listOf(Ref("ClusterSecretStore", null, "vault", "external-secrets.io")), page.links.map { it.second })
    assertEquals("No namespace matches", page(spread(emptyList())).empty?.en())
  }

  @Test
  fun aNamespaceWithoutItComesFirstWithWhy() {
    val page = page(spread(listOf("blog"), "shop" to exists))
    assertEquals("Not in every namespace" to PageHealth.WARN, page.headline?.en() to page.health)
    assertNull("its line says it", page.problem)
    assertEquals(listOf(Triple("shop", exists, false), Triple("blog", null, null)), page.entries.map { Triple(it.title, it.detail?.en(), it.ok) })
  }

  @Test
  fun nowNamesTheNamespacesAndTheReasonTheyShare() {
    assertNull(said(spread(listOf("blog"))))
    assertEquals("No ExternalSecret made or updated in shop: $exists", said(spread(listOf("blog"), "shop" to exists)))
    assertEquals("No ExternalSecret made or updated in 5 namespaces: a, b, c +2: $exists", said(spread(emptyList(), *listOf("a", "b", "c", "d", "e").map { it to exists }.toTypedArray())))
    assertEquals("No ExternalSecret made or updated in 2 namespaces: a, b", said(spread(emptyList(), "a" to exists, "b" to "forbidden")))
    assertEquals("The namespaces could not be read: forbidden", said(spread(emptyList(), "unknown" to "forbidden")))
    assertNull("tried again at once", said(spread(emptyList(), "a" to "Operation cannot be fulfilled: the object has been modified; please apply your changes")))
    assertEquals("failed to get target Namespaces", said(spread(emptyList(), conditions = """{"type":"Ready","status":"False","message":"failed to get target Namespaces"}""")))
    assertNull("just made", said(spread(emptyList(), created = "2026-12-24T23:59:00Z", conditions = "")))
  }

  @Test
  fun nowTellsItInAnItemOfItsOwn() {
    val item = ExternalSecretsModule.problems(ExternalSecretsLists(emptyList(), spreads = listOf("ClusterExternalSecret" to listOf(spread(listOf("blog"), "shop" to exists), spread(listOf("blog"))))), now).single()
    assertEquals(Triple("ClusterExternalSecret", "registry", false), Triple(item.kind, item.name, item.failing))
  }

  @Test
  fun theSheetOfAClusterPushSecretSaysWhatIsErased() {
    val erased = SecretSpreads.deleted(push("Delete", "blog", "shop"))
    assertEquals("Its PushSecrets in 2 namespaces go with it, and External Secrets erases from vault what they pushed.", erased.warning?.en())
    assertTrue(erased.typed)
    assertEquals("Its PushSecret in 1 namespace goes with it, and External Secrets erases from its stores what it pushed.", SecretSpreads.deleted(push("Delete", "blog", stores = """{"labelSelector":{"matchLabels":{"team":"web"}}}""")).warning?.en())
    val kept = SecretSpreads.deleted(push("None", "blog", "shop"))
    assertEquals(null to "Its PushSecrets in 2 namespaces go with it. What they pushed stays in the store.", kept.warning?.en() to kept.note?.en())
    assertFalse(kept.typed)
    assertNull(SecretSpreads.deleted(push("Delete")).warning)
    val partly = SecretSpreads.deleted(push("Delete", "blog", failed = """{"namespace":"shop","reason":"the webhook does not answer"}"""))
    assertEquals("Its PushSecrets in 1+ namespaces go with it, and External Secrets erases from vault what they pushed.", partly.warning?.en())
    val refused = SecretSpreads.deleted(push("Delete", failed = """{"namespace":"shop","reason":"the webhook does not answer"}"""))
    assertEquals("The PushSecrets it made before go with it, and External Secrets may erase from vault what they pushed.", refused.warning?.en())
    assertTrue(refused.typed)
  }
}
