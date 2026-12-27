package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The logins of the addresses an object of any kind holds: a word in its YAML, put back by the editor. */
class LoginWordsTest {

  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun app(vararg repositories: String): JsonObject =
    obj("""{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"name":"web","namespace":"argocd","resourceVersion":"41"},"spec":{"project":"default","sources":[${repositories.joinToString(",") { """{"repoURL":"$it"}""" }}]}}""")

  private val web = "https://shop:not-a-real-one@git.example.com/web"
  private val db = "https://shop:not-a-real-two@git.example.com/db"

  private val config = obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"web","namespace":"shop"},"data":{"database":"postgres://web:not-a-real-one@db/web","level":"info"}}""")

  /** [config] with the copy of itself `kubectl apply` keeps. */
  private val applied = JsonObject(config + ("metadata" to JsonObject(config.getValue("metadata").jsonObject + ("annotations" to JsonObject(mapOf(YamlView.LAST_APPLIED to JsonPrimitive(config.toString())))))))

  private fun ok(read: YamlRead): JsonObject = (read as YamlRead.Ok).obj

  private fun refused(text: String, base: JsonObject, written: JsonObject = base) = assertEquals(YamlProblem.Hidden, (YamlEdit.read(text, base, written) as YamlRead.Bad).problem)

  @Test
  fun theYamlTabKeepsTheHostOfAnAddress() {
    val shown = YamlView.render(app(web))
    assertTrue(shown, "https://<hidden>@git.example.com/web" in shown && "not-a-real" !in shown)
    assertTrue("behind Show", YamlView.hides(app(web)) && web in YamlView.render(app(web), redact = false))
    assertFalse(YamlView.hides(app("https://git.example.com/web")))
    assertFalse("in the copy kubectl keeps too", "not-a-real" in YamlView.render(applied))
  }

  @Test
  fun theEditorPutsTheLoginBack() {
    val base = YamlEdit.clean(app(web))
    val text = YamlEdit.write(base)
    assertFalse(text, "not-a-real" in text)
    assertEquals(base, ok(YamlEdit.read(text, base)))
    assertEquals(YamlEdit.clean(app("https://shop:not-a-real-one@git.example.com/shop?ref=main")), ok(YamlEdit.read(text.replace("git.example.com/web", "git.example.com/shop?ref=main"), base)))
    val kept = YamlEdit.clean(applied)
    assertEquals(kept, ok(YamlEdit.read(YamlEdit.write(kept), kept)))
  }

  @Test
  fun aLoginFollowsItsAddressInAList() {
    val base = YamlEdit.clean(app(web, db))
    val text = YamlEdit.write(base)
    val first = "https://<hidden, login 1>@git.example.com/web"
    val second = "https://<hidden, login 2>@git.example.com/db"
    assertTrue(text, first in text && second in text)
    assertEquals(YamlEdit.clean(app(db, web)), ok(YamlEdit.read(text.replace(first, "MOVED").replace(second, first).replace("MOVED", second), base)))
    assertEquals("one login in two places", 1, LoginWords.of(app(web, web)).size)
  }

  @Test
  fun aWordOfNoLoginIsRefused() {
    val two = YamlEdit.clean(app(web, db))
    refused(YamlEdit.write(two).replace("login 2", "login 3"), two)
    refused(YamlEdit.write(two).replace("<hidden, login 2>", "<hidden>"), two)
    val one = YamlEdit.clean(app(web))
    refused(YamlEdit.write(one).replace("<hidden>", "<hidden, new value>"), one)
    refused(YamlEdit.write(one), base = YamlEdit.clean(app("https://shop:not-a-real-two@git.example.com/web")), written = one)
  }

  @Test
  fun aLoginGoesToNoOtherHost() {
    val base = YamlEdit.clean(app(web))
    refused(YamlEdit.write(base).replace("git.example.com/web", "git.example.org/web"), base)
    refused(YamlEdit.write(base).replace("git.example.com/web", "git.example.com:8443/web"), base)
    refused(YamlEdit.write(base).replace("https://<hidden>", "http://<hidden>"), base)
    val other = YamlEdit.clean(app("https://bot:not-a-real-two@ci.example.com/web"))
    refused(YamlEdit.write(base), other)
    val none = YamlEdit.clean(app("https://git.example.com/web"))
    refused(YamlEdit.write(none).replace("https://", "https://<hidden>@"), none)
    val several = YamlEdit.clean(app("mongodb://web:not-a-real-one@first,second/web"))
    assertEquals(several, ok(YamlEdit.read(YamlEdit.write(several), several)))
    refused(YamlEdit.write(several).replace("first,second", "first,third"), several)
    refused(YamlEdit.write(several).replace("first,second", "first"), several)
  }

  @Test
  fun aLoginOfTwoInOneTextLeavesWithItsAddress() {
    fun brokers(value: String) = obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"web"},"data":{"brokers":"$value"}}""")
    val base = brokers("amqp://web:not-a-real-one@first,amqp://web:not-a-real-two@second")
    val text = YamlEdit.write(base)
    assertTrue(text, "amqp://<hidden, login 1>@first,amqp://<hidden, login 2>@second" in text)
    assertEquals(brokers("amqp://web:not-a-real-two@second"), ok(YamlEdit.read(text.replace("amqp://<hidden, login 1>@first,", ""), base)))
    assertEquals(brokers("amqp://web:not-a-real-two@second,amqp://web:not-a-real-one@first"), ok(YamlEdit.read(text.replace("amqp://<hidden, login 1>@first,amqp://<hidden, login 2>@second", "amqp://<hidden, login 2>@second,amqp://<hidden, login 1>@first"), base)))
  }

  @Test
  fun aNewLoginIsSentButNotShown() {
    val now = app(web)
    val base = YamlEdit.clean(now)
    val patch = ObjectEdits.change(now, ok(YamlEdit.read(YamlEdit.write(base).replace("<hidden>", "shop:not-a-real-two"), base)))
    assertTrue(patch.body, "not-a-real-two" in patch.body)
    assertTrue(patch.shown, "not-a-real" !in patch.shown && "https://<hidden>@git.example.com/web" in patch.shown)
    val after = app(web.replace("one", "two"))
    for (diff in listOf(YamlEdit.diff(now, after), ObjectEdits.diff(now, after))) {
      val said = diff.joinToString("\n") { it.text }
      assertTrue(said, "not-a-real" !in said && "https://<hidden, new value>@git.example.com/web" in said)
    }
  }

  @Test
  fun aCopyLeavesTheLoginToBeSet() {
    val copy = YamlEdit.write(YamlCreate.duplicate(applied))
    assertTrue(copy, "postgres://<hidden>@db/web" in copy)
    assertEquals(CreateProblem.Yaml(YamlProblem.Hidden), (YamlCreate.read(copy, null, "shop") as CreateRead.Bad).problem)
    assertEquals(listOf(listOf("data", "database")), InlineCredentials.unset(applied))
    assertTrue(YamlCreate.read(copy.replace("<hidden>", "web:not-a-real-two"), null, "shop") is CreateRead.Ok)
    assertFalse("not-a-real" in YamlCreate.shown(config))
  }

  @Test
  fun anObjectMadeAgainKeepsItsLogin() {
    val gone = YamlCreate.duplicate(applied, again = true)
    val text = YamlEdit.write(gone)
    assertFalse(text, "not-a-real" in text)
    fun read(text: String) = YamlCreate.read(text, null, "shop", gone)
    assertEquals(config, (read(text) as CreateRead.Ok).objects.single().obj)
    assertEquals("for the host it is for", CreateProblem.Yaml(YamlProblem.Hidden), (read(text.replace("@db/", "@elsewhere/")) as CreateRead.Bad).problem)
  }

  @Test
  fun aPageAndAFormShowNoLogin() {
    assertEquals(listOf("database" to true, "level" to false), KindPages.configMap(config).values.map { it.key to it.hidden })
    val site = obj("""{"apiVersion":"example.com/v1","kind":"Site","metadata":{"name":"a"},"spec":{"url":"$web","title":"Shop"}}""")
    assertEquals("https://<hidden>@git.example.com/web", PlainFields.page(site)!!.values.single { it.key == "url" }.value)
    assertTrue(InlineCredentials.isSpecField(site, "url"))
    assertFalse(InlineCredentials.isSpecField(site, "title"))
    assertFalse(YamlView.LAST_APPLIED in ObjectEdits.annotations(applied))
    val schemas =
      """{"components":{"schemas":{"com.example.v1.Site":{"type":"object","x-kubernetes-group-version-kind":[{"group":"example.com","kind":"Site","version":"v1"}],
        "properties":{"spec":{"type":"object","properties":{"url":{"type":"string"},"title":{"type":"string"}}}}}}}}"""
    val form = EditForm.of(ResourceType("Site", "example.com", "v1", "sites", namespaced = true), KindSchemas.fromOpenApi(OpenApiIndex.of(schemas)!!, "example.com", "v1", "Site")!!, site)!!
    assertEquals(listOf("Shop"), form.typed.values.toList())
  }
}
