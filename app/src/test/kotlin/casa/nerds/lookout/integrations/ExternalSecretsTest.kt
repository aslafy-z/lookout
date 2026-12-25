package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.txt
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalSecretsTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")
  private val samples = Json.parseToJsonElement(File("src/test/resources/external-secrets/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  /** An ExternalSecret of the namespace shop that reads from [store]; [refreshed] is null for one that never made its Secret. */
  private fun secret(
    name: String,
    ready: String? = "False",
    refreshed: String? = "2026-12-22T00:00:00Z",
    message: String = "could not get secret data from provider",
    store: String = "vault",
    spec: String = "",
    created: String = "2026-12-01T00:00:00Z",
    since: String = "2026-12-24T00:00:00Z",
  ): JsonObject {
    val condition = ready?.let { """{"type":"Ready","status":"$it","reason":"SecretSyncedError","message":"$message","lastTransitionTime":"$since"}""" }.orEmpty()
    val at = refreshed?.let { """"refreshTime":"$it",""" }.orEmpty()
    return json(
      """{"metadata":{"namespace":"shop","name":"$name","creationTimestamp":"$created"},"spec":{"refreshInterval":"1h","secretStoreRef":{"kind":"ClusterSecretStore","name":"$store"}$spec},"status":{$at"conditions":[$condition]}}"""
    )
  }

  private fun store(name: String, ready: String = "False", namespace: String? = null) =
    json("""{"metadata":{${namespace?.let { """"namespace":"$it",""" }.orEmpty()}"name":"$name","creationTimestamp":"2026-12-01T00:00:00Z"},"spec":{"provider":{"vault":{}}},"status":{"conditions":[{"type":"Ready","status":"$ready","message":"unable to validate store"}]}}""")

  private fun problems(secrets: List<JsonObject>, cluster: List<JsonObject> = emptyList(), own: List<JsonObject> = emptyList(), causes: Map<Subject, String> = emptyMap()): List<AttentionItem.OfModule> =
    ExternalSecretsModule.problems(ExternalSecretsLists(secrets, listOf("SecretStore" to own, "ClusterSecretStore" to cluster), causes), now)

  private fun KindPage.rows() = rows.associate { (label, value) -> label.en() to value.en() }

  @Test
  fun aSecretThatWasNeverMadeFailsAndOneThatKeepsItsValuesAsksForALook() {
    val items = problems(listOf(secret("fine", "True", "2026-12-24T23:30:00Z"), secret("old"), secret("new", refreshed = null), secret("starting", null, null, created = "2026-12-24T23:59:00Z")))
    assertEquals(listOf("new" to true, "old" to false), items.map { it.name to it.failing })
    assertEquals(listOf(Reason.FAILING, Reason.STALE), items.map { it.trouble })
    assertEquals(listOf("could not get secret data from provider", "Last refreshed 3 d ago: could not get secret data from provider"), items.map { it.message.en() })
  }

  @Test
  fun theEventTellsWhichKeyAndWhy() {
    val vault = "cannot read secret data from Vault: Error making API request.\n\nURL: GET https://vault.example:8200/v1/kv/data/shop/db\nCode: 403. Errors:\n\n* 1 error occurred:\n\t* permission denied\n\n"
    val obj = samples.getValue("ExternalSecret")
    assertEquals("shop/db: cannot read secret data from Vault: permission denied (403)", ExternalSecretsPages.said("error processing spec.data[0] (key: shop/db), err: $vault", obj))
    assertEquals("shop/payment: Secret does not exist", ExternalSecretsPages.said("error processing spec.dataFrom[0].extract, err: Secret does not exist", obj))
    assertEquals("session-key: no such generator", ExternalSecretsPages.said("error processing spec.dataFrom[2].sourceRef.generatorRef, err: no such generator", obj))
    assertEquals("Secret does not exist", ExternalSecretsPages.said("error processing spec.dataFrom[9].extract, err: Secret does not exist", obj))
    assertEquals("unable to log in with Kubernetes auth: permission denied (403)", ExternalSecretsPages.said("could not get provider client: unable to log in with Kubernetes auth: Error making API request.\n\nURL: PUT https://vault.example:8200/v1/auth/lab/login\nCode: 403. Errors:\n\n* permission denied", obj))
    assertEquals("target is owned by another", ExternalSecretsPages.said("target is owned by another", obj))
  }

  @Test
  fun aStoreStandsForTheSecretsThatGetNothingFromIt() {
    val elsewhere = secret("elsewhere", store = "other")
    val owned = secret("owned", message = "target is owned by another ExternalSecret")
    val items = problems(listOf(secret("a"), secret("b", "True", "2026-12-24T23:30:00Z"), owned, elsewhere), cluster = listOf(store("vault"), store("other", "True")), causes = mapOf(Subject("ClusterSecretStore", "", "vault") to "connection refused"))
    assertEquals(listOf("vault", "elsewhere", "owned"), items.map { it.name })
    val vault = items.first()
    assertEquals("connection refused", vault.message.en())
    assertEquals("every one that reads from it keeps its old values", 3, vault.holds)
    assertEquals(listOf(Subject("ExternalSecret", "shop", "a")), vault.standsFor)
    assertEquals("external_secrets", vault.id.reasonClass)
  }

  @Test
  fun aStoreIsTheOneOfTheNamespaceOfTheSecret() {
    val own = json("""{"metadata":{"namespace":"shop","name":"a"},"spec":{"secretStoreRef":{"name":"local"}},"status":{"conditions":[{"type":"Ready","status":"False","message":"could not get secret data from provider"}]}}""")
    val items = problems(listOf(own), own = listOf(store("local", namespace = "blog"), store("local", namespace = "shop")))
    assertEquals(listOf("blog" to 0, "shop" to 1), items.map { it.namespace to it.holds })
  }

  @Test
  fun aRefreshThatNeverCameIsTold() {
    val late = problems(listOf(secret("late", "True", "2026-12-24T20:00:00Z"))).single()
    assertEquals("Its refresh was due 3 h ago: its controller may be stopped", late.message.en())
    assertFalse(late.failing)
    assertTrue("one interval more is on its way", problems(listOf(secret("due", "True", "2026-12-24T22:30:00Z"))).isEmpty())
    assertTrue("made once", problems(listOf(secret("once", "True", "2026-12-01T00:00:00Z", spec = ""","refreshPolicy":"CreatedOnce""""))).isEmpty())
  }

  @Test
  fun theReadTakesTheCausesFromTheEventsOnlyWhenOneIsInTrouble() = runBlocking {
    val server = FakeServer()
    val asked = mutableListOf<String>()
    var secrets = listOf(secret("fine", "True", Instant.now().toString()))
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      synchronized(asked) { asked += path }
      when {
        path.endsWith("/externalsecrets") -> MockResponse(body = """{"items":$secrets}""")
        path.endsWith("/events") -> MockResponse(body = """{"metadata":{},"items":[${event("a", "Warning", "Secret does not exist", "2026-12-24T10:00:00Z")},${event("a", "Warning", "older", "2026-12-23T10:00:00Z")},${event("a", "Normal", "secret updated", "2026-12-24T11:00:00Z")}]}""")
        else -> MockResponse(body = """{"items":[]}""")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val versions: VersionOf = { _, _ -> "v1" }
    assertTrue(ExternalSecretsModule.read(kube, versions).causes.isEmpty())
    assertFalse(asked.any { it.endsWith("/events") })
    secrets = listOf(secret("a"))
    assertEquals(mapOf(Subject("ExternalSecret", "shop", "a") to "Secret does not exist"), ExternalSecretsModule.read(kube, versions).causes)
  }

  private fun event(name: String, type: String, message: String, at: String) =
    """{"metadata":{"name":"e"},"involvedObject":{"kind":"ExternalSecret","namespace":"shop","name":"$name"},"type":"$type","reason":"UpdateFailed","message":"$message","lastTimestamp":"$at"}"""

  @Test
  fun thePageOfASecretSaysWhatItReadsAndWhen() {
    val page = ExternalSecretsPages.secret(samples.getValue("ExternalSecret"), now)
    assertEquals("Synced", page.headline?.en())
    assertNull(page.problem)
    assertEquals(listOf("30 min ago" to "refreshed", "30 min" to "to next refresh"), page.stats.map { it.value.en() to it.label.en() })
    assertEquals("every 1h", page.rows()["Refresh"])
    assertEquals("DATABASE_URL", page.rows()["Written as"])
    assertEquals("Merge: adds its keys to a Secret made elsewhere", page.rows()["Creation policy"])
    assertEquals(
      listOf("user" to "shop/db · username · 3", "password" to "shop/db · password · from local", "shop/payment" to "every key in it", "shop · ^mail- · team=shop" to "every secret that matches", "session-key" to "made by a generator, Password"),
      page.entries.map { it.title to it.detail?.en() },
    )
    assertEquals(Ref("Password", "shop", "session-key", "generators.external-secrets.io"), page.entries.last().target)
    assertEquals(
      listOf("store" to Ref("ClusterSecretStore", null, "vault", "external-secrets.io"), "store" to Ref("SecretStore", "shop", "local", "external-secrets.io"), "secret" to Ref("Secret", "shop", "checkout-env")),
      page.links.map { (label, ref) -> label.en() to ref },
    )
  }

  @Test
  fun aFailingSecretPointsAtTheValueThatFails() {
    val obj = secret("a", spec = ""","data":[{"secretKey":"user","remoteRef":{"key":"db"}},{"secretKey":"password","remoteRef":{"key":"db-admin"}}]""")
    val page = ExternalSecretsPages.secret(obj, now, "error processing spec.data[1] (key: db-admin), err: Secret does not exist")
    assertEquals("Not refreshed", page.headline?.en())
    assertEquals(PageHealth.WARN, page.health)
    assertEquals("since when is in its tile", "db-admin: Secret does not exist", page.problem?.en())
    assertEquals(listOf(null, false), page.entries.map { it.ok })
    assertEquals("Not synced", ExternalSecretsPages.secret(secret("a", refreshed = null), now).headline?.en())
  }

  @Test
  fun aSecretItsPolicyLeavesWithoutValuesSaysSo() {
    fun page(reason: String) = ExternalSecretsPages.secret(json(secret("a", "True", "2026-12-24T23:30:00Z").toString().replace("SecretSyncedError", reason)), now)
    assertEquals(txt(R.string.es_missing), page("SecretMissing").headline)
    assertEquals(txt(R.string.es_deleted), page("SecretDeleted").headline)
    assertEquals(PageHealth.WARN, page("SecretDeleted").health)
    assertNull(page("SecretSynced").health)
  }

  @Test
  fun thePageOfAStoreSaysWhatIsBehindItAndWhoReadsIt() {
    val readers = ExternalSecretsPages.Readers(listOf(secret("fine", "True", "2026-12-24T23:30:00Z"), secret("old"), secret("new", refreshed = null)))
    val page = ExternalSecretsPages.store(samples.getValue("ClusterSecretStore"), now, readers = readers)
    assertEquals("Ready", page.headline?.en())
    assertEquals(listOf("Vault" to "type", "3" to "ExternalSecrets"), page.stats.map { it.value.en() to it.label.en() })
    assertEquals(
      mapOf("Server" to "https://vault.example:8200", "Path" to "kv", "Version" to "v2", "Signs in with" to "kubernetes · external-secrets · lab", "Namespaces" to "shop, ^team-, secrets=vault"),
      page.rows(),
    )
    assertEquals(listOf("new" to false, "old" to false, "fine" to true), page.entries.map { it.title to it.ok })
    assertEquals(listOf(false, true, false), page.entries.map { it.look })
    val local = ExternalSecretsPages.store(samples.getValue("SecretStore"), now)
    assertEquals(listOf(Ref("Secret", "shop", "aws-login")), local.links.map { it.second })
    assertEquals("eu-west-3", local.rows()["region"])
    assertEquals("The last check gave no answer", local.problem?.en())
    assertEquals(PageHealth.WARN, local.health)
    val answer = "Get \"https://aws.example/?Action=Get&Signature=abc\": dial tcp: i/o timeout"
    assertEquals("The last check gave no answer: Get \"https://aws.example/\": dial tcp: i/o timeout", ExternalSecretsPages.store(samples.getValue("SecretStore"), now, answer).problem?.en())
  }

  @Test
  fun whatAWebhookSignsInWithIsNotShown() {
    fun webhook(url: String) =
      json("""{"metadata":{"name":"hook"},"spec":{"provider":{"webhook":{"method":"POST","url":"$url","body":"{\"password\":\"s3cret\"}"}}},"status":{"conditions":[{"type":"Ready","status":"False"}]}}""")
    val page = ExternalSecretsPages.store(webhook("https://bot:{{ .auth.pass }}@api.example/{{ .remoteRef.key }}?token=s3cret"), now, "failed to call endpoint: Get \"https://bot:s3cret@api.example/db?token=s3cret\": EOF")
    assertEquals(mapOf("method" to "POST", "url" to "https://api.example/{{ .remoteRef.key }}"), page.rows())
    assertEquals("failed to call endpoint: Get \"https://api.example/db\": EOF", page.problem?.en())
    assertEquals("a question? (see https://docs.example/a)", BareUrls.within("a question? (see https://docs.example/a)"))
    assertEquals("ssh.example:22?", BareUrls.field("ssh.example:22?"))
  }

  @Test
  fun aLateRefreshBlamesNoValue() {
    val late = secret("a", "True", refreshed = "2026-12-24T20:00:00Z", spec = ""","data":[{"secretKey":"user","remoteRef":{"key":"db"}}]""")
    assertEquals(listOf<Boolean?>(null), ExternalSecretsPages.secret(late, now, "error processing spec.data[0] (key: db), err: Secret does not exist").entries.map { it.ok })
  }

  @Test
  fun aRefreshIsOfferedWhereItChangesSomething() {
    val path = "/apis/external-secrets.io/v1/namespaces/shop/externalsecrets/a"
    fun actions(obj: JsonObject, kind: String = "ExternalSecret") = IntegrationModules.actions("external-secrets.io", kind, obj, path)
    assertEquals(listOf(ExternalSecretsWrites.Refresh(path, "shop", "a", "2026-12-22T00:00:00Z", ready = false, since = "2026-12-24T00:00:00Z")), actions(secret("a")))
    val once = ""","refreshPolicy":"CreatedOnce""""
    assertTrue("it keeps its first values", actions(secret("a", "True", spec = once)).isEmpty())
    assertEquals("it has none yet", 1, actions(secret("a", refreshed = null, spec = once)).size)
    assertEquals(1, actions(secret("a", "True", spec = ""","refreshPolicy":"OnChange"""")).size)
    assertTrue(actions(store("vault", namespace = "shop"), "SecretStore").isEmpty())
  }

  @Test
  fun aRefreshEndsOnceItIsDatedOrFails() {
    val follow = ExternalSecretsWrites.Refresh("/p", "shop", "a", "2026-12-22T00:00:00Z", ready = true, since = "2026-12-01T00:00:00Z").follow
    assertNull(follow.ended(secret("a", "True", since = "2026-12-01T00:00:00Z")))
    assertEquals("Refreshed", follow.ended(secret("a", "True", "2026-12-25T00:00:00Z", since = "2026-12-01T00:00:00Z"))?.text?.en())
    val failed = follow.ended(secret("a"))
    assertEquals("Not refreshed" to true, failed?.text?.en() to failed?.trouble)
    val again = ExternalSecretsWrites.Refresh("/p", "shop", "a", "2026-12-22T00:00:00Z", ready = false, since = "2026-12-24T00:00:00Z").follow
    assertNull("failing as before", again.ended(secret("a")))
    assertEquals("Asked, and still not synced. Its last event says why.", again.late.en())
  }

  @Test
  fun aSecretLinksToWhatFillsIt() {
    val read = ExternalSecretsLists(listOf(samples.getValue("ExternalSecret"), secret("blog")))
    val checkout = ObjectKey("ExternalSecret", "shop", "checkout", "external-secrets.io")
    fun filled(name: String, owners: String = "[]") =
      ExternalSecretsModule.marked(MarkedObject(json("""{"metadata":{"ownerReferences":$owners}}"""), "Secret", "shop", name, emptyMap(), emptyMap()), "", { true }, read).map { it.said.en() to it.target }
    assertEquals(listOf("filled by" to checkout), filled("checkout-env"))
    assertTrue("told as its owner", filled("checkout-env", """[{"kind":"ExternalSecret","name":"checkout"}]""").isEmpty())
    assertTrue(filled("checkout").isEmpty())
    assertEquals(listOf("blog"), ExternalSecretsModule.makers("Secret", "shop", "blog", read).map { it.name })
    assertTrue(ExternalSecretsModule.makers("ConfigMap", "shop", "blog", read).isEmpty())
    assertTrue(ExternalSecretsModule.holds(checkout, read))
  }
}
