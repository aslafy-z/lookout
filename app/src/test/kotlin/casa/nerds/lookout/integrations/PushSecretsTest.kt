package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushSecretsTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")
  private val given = """"ClusterSecretStore/vault":{"db/password":{"match":{"secretKey":"password","remoteRef":{"remoteKey":"db","property":"password"}}},"db-all":{"match":{"remoteRef":{"remoteKey":"db-all"}}}}"""
  private val failed = """"status":"False","reason":"Errored","message":"set secret failed: permission denied""""

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  /** A PushSecret of the namespace shop, whose Secret is `db`. */
  private fun push(
    name: String = "to-vault",
    ready: String? = """"status":"True","reason":"Synced","message":"PushSecret synced successfully"""",
    refreshed: String? = "2026-12-24T23:30:00Z",
    pushed: String = given,
    policy: String = "Delete",
    selector: String = """{"secret":{"name":"db"}}""",
    every: String = "1h0m0s",
    spec: String = "",
  ): JsonObject =
    json(
      """{"apiVersion":"external-secrets.io/v1alpha1","metadata":{"namespace":"shop","name":"$name","creationTimestamp":"2026-12-01T00:00:00Z"},
        "spec":{"refreshInterval":"$every","deletionPolicy":"$policy","updatePolicy":"Replace","secretStoreRefs":[{"kind":"ClusterSecretStore","name":"vault"}],"selector":$selector$spec},
        "status":{"refreshTime":${refreshed?.let { "\"$it\"" }},"syncedPushSecrets":{$pushed},"conditions":[${ready?.let { """{"type":"Ready",$it}""" }.orEmpty()}]}}"""
    )

  private fun KindPage.rows() = rows.associate { (label, value) -> label.en() to value.en() }

  @Test
  fun thePageSaysWhatWentWhereAndWhen() {
    val page = PushSecrets.page(push(spec = ""","data":[{"match":{"secretKey":"user","remoteRef":{"remoteKey":"db","property":"user"}}}]"""), now)
    assertEquals("Pushed", page.headline?.en())
    assertNull(page.problem)
    assertEquals(listOf("30 min ago" to "pushed", "30 min" to "to next refresh"), page.stats.map { it.value.en() to it.label.en() })
    assertEquals("ClusterSecretStore/vault", page.rows()["Store"])
    assertEquals("Delete: what it pushed is erased from the store with it, and once its Secret is gone (External Secrets 2.3 and later)", page.rows()["Deletion policy"])
    assertEquals(
      listOf(Triple("db/password", "from the key password", null), Triple("db-all", "the whole Secret", null), Triple("db/user", "from the key user", null)),
      page.entries.map { Triple(it.title, it.detail?.en(), it.ok) },
    )
    assertEquals(listOf(Ref("ClusterSecretStore", null, "vault", "external-secrets.io"), Ref("Secret", "shop", "db")), page.links.map { it.second })
  }

  @Test
  fun oneThatNeverPushedFailsAndMarksWhatIsMissing() {
    val rules = ""","data":[{"match":{"secretKey":"user","remoteRef":{"remoteKey":"db"}}}],"dataTo":[{"storeRef":{"name":"vault"}},{"storeRef":{"name":"vault"},"remoteKey":"all","match":{"regexp":"^DB_"}}]"""
    val page = PushSecrets.page(push(ready = failed, refreshed = null, pushed = "", spec = rules), now)
    assertEquals("Not pushed", page.headline?.en())
    assertEquals("set secret failed: permission denied", page.problem?.en())
    assertEquals(PageHealth.FAIL, page.health)
    assertEquals(
      listOf(Triple("db", "from the key user", false), Triple(".*", "each key that matches, under its own name", false), Triple("all", "the keys ^DB_, as one secret", false)),
      page.entries.map { Triple(it.title, it.detail?.en(), it.ok) },
    )
  }

  @Test
  fun oneThatPushedBeforeIsAmberWithSinceWhen() {
    val trouble = PushSecrets.trouble(push(ready = failed, refreshed = "2026-12-22T00:00:00Z"), now)
    assertEquals("Last pushed 3 d ago: set secret failed: permission denied", trouble?.message?.en())
    assertFalse(trouble!!.failing)
    val late = PushSecrets.trouble(push(refreshed = "2026-12-24T18:00:00Z"), now)
    assertEquals("Its refresh was due 5 h ago: its controller may be stopped", late?.message?.en())
    assertNull("pushed once", PushSecrets.trouble(push(refreshed = "2026-12-01T00:00:00Z", every = "0s"), now))
  }

  @Test
  fun aSecretThatIsGoneTookWhatWasPushedWithIt() {
    val gone = push(ready = """"status":"False","reason":"SourceDeleted","message":"source secret deleted; provider secrets cleaned up"""", pushed = "")
    val page = PushSecrets.page(gone, now)
    assertEquals("Erased from the store" to "The Secret db is gone, and what was pushed from it with it", page.headline?.en() to page.problem?.en())
    assertEquals(listOf("ClusterSecretStore"), page.links.map { it.second.kind })
  }

  @Test
  fun theSheetOfAPushSecretSaysWhatItErases() {
    val erased = PushSecrets.deleted(push())
    assertEquals("External Secrets erases from vault the 2 secrets it pushed there.", erased.warning?.en())
    assertEquals("Erased there: db/password, db-all", erased.note?.en())
    assertTrue(erased.typed)
    val kept = PushSecrets.deleted(push(policy = "None"))
    assertEquals(null to "What it pushed stays in the store.", kept.warning?.en() to kept.note?.en())
    assertFalse(kept.typed)
    assertNull("nothing pushed yet", PushSecrets.deleted(push(pushed = "")).warning)
  }

  @Test
  fun theSheetOfASecretSaysWhatGoesFromTheStoreAfterIt() {
    val all = listOf(push(), push("kept", policy = "None"), push("empty", pushed = ""))
    val said = PushSecrets.followed(all, "db")
    assertEquals("At its next refresh, the PushSecret to-vault erases from vault what it pushed from this Secret, unless it is back by then (External Secrets 2.3 and later).", said?.warning?.en())
    assertTrue(said!!.typed)
    assertNull(PushSecrets.followed(all, "other"))
    assertNull(PushSecrets.followed(all.drop(1), "db"))
    val once = PushSecrets.followed(listOf(push("once", every = "0s")), "db")
    assertEquals("The next time it changes, the PushSecret once erases from vault what it pushed from this Secret, unless it is back by then (External Secrets 2.3 and later).", once?.warning?.en())
  }

  @Test
  fun oneThatPicksByLabelMayEraseOrForgetWhatItPushed() {
    val selector = """{"secret":{"selector":{"matchLabels":{"app":"db"}}}}"""
    val each = push("each", selector = selector, spec = ""","dataTo":[{"storeRef":{"name":"vault"}}]""")
    val same = push("same", selector = selector, spec = ""","data":[{"match":{"secretKey":"user","remoteRef":{"remoteKey":"db"}}}]""")
    val db = mapOf("app" to "db")
    val several = mapOf("db" to db, "db-2" to db, "web" to emptyMap())
    val said = PushSecrets.followed(listOf(each), "db", several)
    assertEquals("The PushSecret each may erase from vault what it pushed from this Secret, as the other Secrets it picks do not hold it.", said?.warning?.en())
    assertNull("which places are its own is not known", said?.note)
    assertTrue(said!!.typed)
    assertNull("every Secret is pushed to the same places", PushSecrets.followed(listOf(same), "db", several))
    assertNull("not one it picks", PushSecrets.followed(listOf(each), "web", several))
    val last = PushSecrets.followed(listOf(each), "db", mapOf("db" to db, "web" to emptyMap()))
    assertNull(last?.warning)
    assertEquals("What the PushSecret each pushed from it stays in vault, and is not erased with the PushSecret either: it forgets it with the last Secret it picks.", last?.note?.en())
    assertFalse(last!!.typed)
  }

  @Test
  fun aSecretListsWhatPushesItByNameOrByLabel() {
    val labelled = push(selector = """{"secret":{"selector":{"matchLabels":{"app":"db"}}}}""")
    assertTrue(PushSecrets.pushes(push(), "db", emptyMap()))
    assertFalse(PushSecrets.pushes(push(), "other", mapOf("app" to "db")))
    assertTrue(PushSecrets.pushes(labelled, "any", mapOf("app" to "db")))
    assertFalse(PushSecrets.pushes(labelled, "any", emptyMap()))
    assertFalse("a generator", PushSecrets.pushes(push(selector = """{"generatorRef":{"kind":"Password","name":"p"}}"""), "db", emptyMap()))
    assertEquals("PushSecret · to vault", PushSecrets.line(push()).detail?.en())
  }

  private fun problems(pushes: List<JsonObject>, stores: List<JsonObject> = emptyList()): List<AttentionItem.OfModule> =
    ExternalSecretsModule.problems(ExternalSecretsLists(emptyList(), listOf("ClusterSecretStore" to stores), pushes = pushes), now)

  @Test
  fun aStoreThatDoesNotAnswerStandsForWhatDoesNotReachIt() {
    val pushes = listOf(push("never", ready = failed, refreshed = null, pushed = ""), push("before", ready = failed), push("fine"))
    assertEquals(listOf("never" to true, "before" to false), problems(pushes).map { it.name to it.failing })
    assertEquals(2, problems(pushes).map { it.trouble }.distinct().size)
    val store = json("""{"metadata":{"name":"vault","creationTimestamp":"2026-12-01T00:00:00Z"},"status":{"conditions":[{"type":"Ready","status":"False","message":"sealed"}]}}""")
    val item = problems(pushes, listOf(store)).single()
    assertEquals("vault" to 3, item.name to item.holds)
    assertEquals(setOf(Subject("PushSecret", "shop", "never"), Subject("PushSecret", "shop", "before")), item.standsFor.toSet())
  }

  @Test
  fun theDeleteOfASecretReadsThePushSecretsOfItsNamespace() = runBlocking {
    val server = FakeServer()
    var refused = false
    var item = push()
    val asked = mutableListOf<String>()
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      synchronized(asked) { asked += path }
      when {
        refused || path == "/api/v1/namespaces/shop/secrets" -> MockResponse(code = 403, body = """{"kind":"Status","code":403}""")
        path == "/apis/external-secrets.io/v1alpha1/namespaces/shop/pushsecrets" -> MockResponse(body = """{"items":[$item]}""")
        else -> MockResponse(code = 404, body = "{}")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val served: VersionOf = { _, _ -> "v1alpha1" }
    val secret = Ref("Secret", "shop", "db")
    assertTrue(ExternalSecretsModule.followed(secret, kube, served)?.warning != null)
    assertNull("no such kind in the cluster", ExternalSecretsModule.followed(secret, kube) { _, _ -> null })
    assertNull(ExternalSecretsModule.followed(Ref("ConfigMap", "shop", "db"), kube, served))
    assertFalse(asked.any { it.endsWith("/secrets") })
    item = push(selector = """{"secret":{"selector":{"matchLabels":{"app":"db"}}}}""")
    assertEquals("which Secrets it picks is not known", listOf("Secret"), ExternalSecretsModule.followed(secret, kube, served)?.unread)
    refused = true
    assertEquals(listOf("PushSecret"), ExternalSecretsModule.followed(secret, kube, served)?.unread)
  }
}
