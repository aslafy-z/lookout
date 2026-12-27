package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.SealedSecrets.Made
import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SealedSecretsTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  private val sample = Json.parseToJsonElement(File("src/test/resources/sealed-secrets/objects.json").readText()).jsonArray.single().jsonObject

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  /** A SealedSecret of the namespace shop with the keys password, token and user, refused with [refusal]. */
  private fun refused(refusal: String, name: String = "db", annotations: String = "", read: Int = 2, template: String = "{}", keys: List<String> = listOf("password", "token", "user")): JsonObject =
    json(
      """{"apiVersion":"bitnami.com/v1alpha1","metadata":{"namespace":"shop","name":"$name","generation":2,"creationTimestamp":"2026-12-01T00:00:00Z","annotations":{$annotations}},
        "spec":{"encryptedData":{${keys.joinToString { "\"$it\":\"AgB0\"" }}},"template":$template},
        "status":{"observedGeneration":$read,"conditions":[{"type":"Synced","status":"False","message":"$refusal"}]}}"""
    )

  private val noKey = "no key could decrypt secret (password, token, user)"

  private fun KindPage.rows() = rows.associate { (label, value) -> label.en() to value.en() }

  @Test
  fun oneThatMadeItsSecretSaysWhereItOpensAndItsKeys() {
    val page = SealedSecrets.page(sample, now)
    assertEquals("Unsealed", page.headline?.en())
    assertNull(page.problem)
    assertNull(page.health)
    assertEquals(mapOf("Type" to "Opaque", "Opens for" to "this name in this namespace"), page.rows())
    assertEquals(listOf("4" to "keys"), page.stats.map { it.value.en() to it.label.en() })
    assertEquals(
      listOf(Triple("DB_PASSWORD", null, null), Triple("PAYMENT_TOKEN", null, null), Triple("seed", "left out of the Secret", null), Triple("DB_URL", "from a template, in clear in this object", null)),
      page.entries.map { Triple(it.title, it.detail?.en(), it.ok) },
    )
    assertEquals(listOf("secret" to Ref("Secret", "shop", "checkout-env")), page.links.map { it.first.en() to it.second })
  }

  @Test
  fun oneThatDoesNotOpenSaysForWhatElseItMayBeSealed() {
    fun why(annotations: String) = SealedSecrets.trouble(refused(noKey, annotations = annotations))?.message?.en()
    assertEquals("No key of this cluster opens its values: the seal may be for another cluster, name or namespace", why(""))
    assertEquals("No key of this cluster opens its values: the seal may be for another cluster or namespace", why(""""sealedsecrets.bitnami.com/namespace-wide":"true""""))
    assertEquals("No key of this cluster opens its values: the seal may be for another cluster", why(""""sealedsecrets.bitnami.com/cluster-wide":"true""""))
  }

  @Test
  fun theKeysThatDoNotOpenAreNamedOrCounted() {
    val one = SealedSecrets.page(refused("no key could decrypt secret (token)"), now, made = Made.BEFORE)
    assertEquals("No key of this cluster opens token: the seal may be for another cluster, name or namespace", one.problem?.en())
    assertEquals(listOf("password" to true, "token" to false, "user" to true), one.entries.map { it.title to it.ok })
    val many = SealedSecrets.trouble(refused("no key could decrypt secret (a, b, c, d)", keys = listOf("a", "b", "c", "d", "e", "f")))
    assertEquals("No key of this cluster opens 4 of its 6 values: the seal may be for another cluster, name or namespace", many?.message?.en())
    val mixed = refused("illegal base64 data at input byte 4 (user); no key could decrypt secret (token)")
    assertEquals("illegal base64 data at input byte 4 (user); no key could decrypt secret (token)", SealedSecrets.trouble(mixed)?.message?.en())
    assertEquals(listOf("token", "user"), SealedSecrets.page(mixed, now).entries.filter { it.ok == false }.map { it.title })
  }

  @Test
  fun aSecretThatIsThereAllTheSameIsLessOfATrouble() {
    val kept = SealedSecrets.page(refused(noKey), now, made = Made.BEFORE)
    assertEquals("Not unsealed" to PageHealth.WARN, kept.headline?.en() to kept.health)
    assertEquals("The Secret keeps what it had", kept.rows()["Secret"])
    assertEquals("when its spec changes, or when its controller starts again", kept.rows()["Next try"])
    val none = SealedSecrets.page(refused(noKey), now, made = Made.NOT)
    assertEquals(PageHealth.FAIL to "not made", none.health to none.rows()["Secret"])
    assertTrue("there is no page to open", none.links.isEmpty())
    val unknown = SealedSecrets.page(refused(noKey), now)
    assertEquals(PageHealth.FAIL to null, unknown.health to unknown.rows()["Secret"])
    val other = SealedSecrets.page(refused("failed update: Resource \\\"db\\\" already exists and is not managed by SealedSecret"), now, made = Made.BEFORE)
    assertEquals("The Secret was there before and is not its own: it is left as it is", other.problem?.en())
    assertEquals("the trouble says it", null, other.rows()["Secret"])
    assertTrue("it is about no key", other.entries.all { it.ok == null })
  }

  @Test
  fun aSecretMadeAfterAFirstTryThatFailedIsNoTrouble() {
    val said = json(
      """{"metadata":{"namespace":"shop","name":"db","uid":"s1","generation":1},"spec":{"encryptedData":{"user":"AgB0"}},
        "status":{"observedGeneration":1,"conditions":[{"type":"Synced","status":"False","message":"$noKey","lastUpdateTime":"2026-12-24T10:00:00Z"}]}}"""
    )
    fun made(at: String, owner: String = "s1") = SealedSecrets.madeOf(said, json("""{"metadata":{"name":"db","creationTimestamp":"$at","ownerReferences":[{"kind":"SealedSecret","uid":"$owner"}]}}"""))
    assertEquals(Made.NOT, SealedSecrets.madeOf(said, null))
    assertEquals(Made.BEFORE, made("2026-12-24T09:59:59Z"))
    assertEquals("the next try may be of the same second", Made.SINCE, made("2026-12-24T10:00:00Z"))
    assertEquals("made by someone else", Made.BEFORE, made("2026-12-24T11:00:00Z", owner = "s0"))
    assertNull(SealedSecrets.trouble(said, Made.SINCE))
    val page = SealedSecrets.page(said, now, made = Made.SINCE)
    assertEquals(Triple("Unsealed", null, null), Triple(page.headline?.en(), page.problem, page.health))
    assertEquals("made since, which its controller does not say", page.rows()["Secret"])
    assertNull(page.rows()["Next try"])
    assertTrue(page.entries.all { it.ok == null })
  }

  @Test
  fun aChangeWaitsForItsController() {
    val changed = refused(noKey, read = 1)
    assertNull("what it says is of before", SealedSecrets.trouble(changed))
    val page = SealedSecrets.page(changed, now)
    assertEquals(Triple("Its last change is not read yet", null, PageHealth.PENDING), Triple(page.headline?.en(), page.problem, page.health))
    fun fresh(made: String) = SealedSecrets.page(json("""{"metadata":{"namespace":"shop","name":"db","generation":1,"creationTimestamp":"$made"},"spec":{"encryptedData":{"user":"AgB0"}}}"""), now)
    assertEquals(Triple("Not read yet", null, PageHealth.PENDING), fresh("2026-12-24T23:59:00Z").let { Triple(it.headline?.en(), it.problem?.en(), it.health) })
    assertEquals(
      Triple("Not read yet", "Its controller says nothing of it: it may be stopped, or not look at this namespace", PageHealth.WARN),
      fresh("2026-12-24T20:00:00Z").let { Triple(it.headline?.en(), it.problem?.en(), it.health) },
    )
  }

  private val server = FakeServer()

  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  private val served: VersionOf = { _, _ -> "v1alpha1" }

  private val asked = CopyOnWriteArrayList<String>()

  /** Answers with [items] for the SealedSecrets, and [secrets] for the Secrets, refused when null. */
  private fun answer(items: List<JsonObject>, secrets: String?) {
    asked.clear()
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      asked += path
      when {
        "authorization.k8s.io" in path -> MockResponse(body = """{"status":{"allowed":true}}""")
        path.endsWith("/sealedsecrets") -> MockResponse(body = """{"items":[${items.joinToString()}]}""")
        path.endsWith("/secrets") && secrets != null -> MockResponse(body = """{"items":[$secrets]}""")
        "/secrets/" in path && secrets != null ->
          Json.parseToJsonElement("[$secrets]").jsonArray.firstOrNull { it.text("metadata", "name") == path.substringAfterLast('/') }?.let { MockResponse(body = it.toString()) } ?: MockResponse(code = 404, body = "{}")
        else -> MockResponse(code = 403, body = "{}")
      }
    }
  }

  private fun read() = runBlocking { withTimeout(10_000) { SealedSecretsModule.read(kube, served) } }

  @Test
  fun nowTellsThoseThatMadeNoSecretFirst() {
    val gone = refused(noKey, "gone").let { o -> JsonObject(o + ("metadata" to json("""{"namespace":"shop","name":"gone","deletionTimestamp":"2026-12-24T00:00:00Z"}"""))) }
    answer(listOf(sample, refused(noKey, "a-kept"), refused(noKey, "lost"), gone), """{"metadata":{"namespace":"shop","name":"a-kept"}}""")
    val items = SealedSecretsModule.problems(read(), now)
    assertEquals(listOf(Triple("lost", true, Reason.FAILING), Triple("a-kept", false, Reason.STALE)), items.map { Triple(it.name, it.failing, it.trouble) })
    assertEquals("No key of this cluster opens its values: the seal may be for another cluster, name or namespace\nThe Secret keeps what it had", items[1].message.en())
    assertTrue("only of the namespace in trouble", "/api/v1/namespaces/shop/secrets" in asked)
  }

  @Test
  fun theSecretsAreReadOnlyWhileOneIsInTrouble() {
    answer(listOf(sample), "")
    assertNull(read().made)
    assertTrue(asked.none { it.endsWith("/secrets") })
    answer(listOf(refused(noKey)), null)
    assertEquals("whether its Secret is there is not known", listOf(true), SealedSecretsModule.problems(read(), now).map { it.failing })
  }

  @Test
  fun aSecretLinksToWhatFillsIt() {
    val lists = SealedLists(listOf(sample))
    val target = ObjectKey("SealedSecret", "shop", "checkout-env", "bitnami.com")
    fun filled(owners: String) =
      SealedSecretsModule.marked(MarkedObject(json("""{"metadata":{"ownerReferences":$owners}}"""), "Secret", "shop", "checkout-env", emptyMap(), emptyMap()), "", { true }, lists).map { it.said.en() to it.target }
    assertEquals(listOf("filled by" to target), filled("[]"))
    assertTrue("told as its owner", filled("""[{"kind":"SealedSecret","name":"checkout-env"}]""").isEmpty())
    assertEquals(listOf(target), SealedSecretsModule.makers("Secret", "shop", "checkout-env", lists).map { it.target })
    assertTrue(SealedSecretsModule.makers("Secret", "shop", "other", lists).isEmpty())
    assertTrue(SealedSecretsModule.makers("ConfigMap", "shop", "checkout-env", lists).isEmpty())
  }

  @Test
  fun theDeleteOfAKeyOfTheControllerIsTyped() {
    fun followed(name: String, versionOf: VersionOf = served) = runBlocking { withTimeout(10_000) { SealedSecretsModule.followed(Ref("Secret", "sealed-secrets", name), kube, versionOf) } }
    answer(
      emptyList(),
      """{"metadata":{"namespace":"sealed-secrets","name":"key-1","labels":{"sealedsecrets.bitnami.com/sealed-secrets-key":"active"}}},{"metadata":{"namespace":"sealed-secrets","name":"other"}}""",
    )
    val key = followed("key-1")
    assertEquals("This is a key of Sealed Secrets. What was sealed with it opens with no other key: without a copy, its SealedSecrets make no Secret again.", key?.warning?.en())
    assertEquals(true, key?.typed)
    assertNull(followed("other"))
    assertNull("not in this cluster", followed("key-1") { _, _ -> null })
    assertNull("gone already", followed("key-0"))
    assertEquals("its label tells it without the kinds of the cluster", true, followed("key-1") { _, _ -> error("not read") }?.typed)
    answer(emptyList(), null)
    val unread = followed("key-1")
    assertEquals("Whether this is a key of Sealed Secrets could not be read. What was sealed with such a key opens with no other.", unread?.note?.en())
    assertEquals(null to true, unread?.warning to unread?.typed)
  }

  @Test
  fun theDeleteOfASecretSaysWhatEveryModuleSays() {
    answer(emptyList(), """{"metadata":{"namespace":"sealed-secrets","name":"key-1","labels":{"sealedsecrets.bitnami.com/sealed-secrets-key":"active"}}}""")
    val said = runBlocking { withTimeout(10_000) { IntegrationModules.followed(Ref("Secret", "sealed-secrets", "key-1"), kube, served) } }
    assertEquals("the PushSecrets are refused", listOf("PushSecret"), said?.unread)
    assertTrue(said?.warning?.en().orEmpty().startsWith("This is a key of Sealed Secrets."))
    assertEquals(true, said?.typed)
    val both = ModuleDelete(warning = raw("a"), effect = R.string.ss_values) + ModuleDelete(goes = listOf(KindCount("Pod", 2)), warning = raw("b"), note = raw("c"), effect = R.string.ss_kept)
    assertEquals(listOf("a\nb", "c", R.string.ss_values, false), listOf(both.warning?.en(), both.note?.en(), both.effect, both.typed))
    assertEquals(listOf(KindCount("Pod", 2)), both.goes)
  }

  @Test
  fun aSecretWithoutAnOwnerStaysWhenItsSealedSecretGoes() {
    assertTrue("its owner reference tells", SealedSecrets.deleted(sample).stays.isEmpty())
    val orphan = refused(noKey, template = """{"metadata":{"annotations":{"sealedsecrets.bitnami.com/skip-set-owner-references":"true"}}}""")
    assertEquals(listOf(KindCount("Secret", 1)), SealedSecrets.deleted(orphan).stays)
    assertEquals("the Secret stays when this is deleted", SealedSecrets.page(orphan, now).rows()["Deletion policy"])
    assertNull("a kind of that name of another group", SealedSecretsModule.deletes("SealedSecret", "example.org"))
  }
}
