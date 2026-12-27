package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The values whose name says that they are a credential, in an object of any kind: a word in its YAML, put back by the editor. */
class NamedCredentialsTest {

  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun set(name: String, value: String) = """{"name":"$name","value":"$value"}"""

  private val level = set("LOG_LEVEL", "info")
  private val password = set("DB_PASSWORD", "not-a-real-one")
  private val token = set("API_TOKEN", "not-a-real-two")

  private fun web(vararg env: String): JsonObject =
    obj(
      """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop","resourceVersion":"41"},
         "spec":{"template":{"spec":{"containers":[{"name":"web","image":"nginx","env":[${env.joinToString(",")}]}]}}}}"""
    )

  private val live = web(level, password, token)
  private val base = YamlEdit.clean(live)

  private fun paths(obj: JsonObject) = InlineCredentials.paths(obj).map { InlineCredentials.text(it) }

  private fun ok(read: YamlRead): JsonObject = (read as YamlRead.Ok).obj

  private fun refused(text: String) = assertEquals(YamlProblem.Hidden, (YamlEdit.read(text, base) as YamlRead.Bad).problem)

  @Test
  fun aVariableIsHiddenByItsName() {
    val env = "spec.template.spec.containers[0].env"
    assertEquals(listOf("$env[1].value", "$env[2].value"), paths(live))
    val source = """{"name":"DB_PASSWORD","valueFrom":{"secretKeyRef":{"name":"db","key":"password"}}}"""
    val plain = web(source, set("DB_PASSWORD_FILE", "/run/db"), set("REQUIRE_TOKEN", "true"), set("PGPASSWORD", "$(DB_PASSWORD)"), set("TOKEN", ""), """{"name":"TOKEN"}""", set("MAX_TOKENS", "4096"))
    assertEquals(emptyList<String>(), paths(plain))
    assertFalse(YamlView.hides(plain))
    val cron = obj("""{"apiVersion":"batch/v1","kind":"CronJob","spec":{"jobTemplate":{"spec":{"template":{"spec":{"initContainers":[{"name":"a","env":[$password]}]}}}}}}""")
    assertEquals(listOf("spec.jobTemplate.spec.template.spec.initContainers[0].env[0].value"), paths(cron))
  }

  @Test
  fun aParameterOfAChartAndAHeaderAreToo() {
    val source = """"helm":{"parameters":[${set("db.password", "not-a-real-one")},${set("image.tag", "1.4")}]}"""
    val app = obj("""{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","spec":{"source":{$source}},"status":{"sync":{"comparedTo":{"source":{$source}}}}}""")
    assertEquals(listOf("spec.source.helm.parameters[0].value", "status.sync.comparedTo.source.helm.parameters[0].value"), paths(app))
    val headers = """[${set("Authorization", "Basic abc")},${set("X-Team", "shop")}]"""
    val probe = obj("""{"apiVersion":"v1","kind":"Pod","spec":{"containers":[{"name":"a","livenessProbe":{"httpGet":{"path":"/","httpHeaders":$headers}}}]}}""")
    assertEquals(listOf("spec.containers[0].livenessProbe.httpGet.httpHeaders[0].value"), paths(probe))
    val route = obj("""{"apiVersion":"gateway.networking.k8s.io/v1","kind":"HTTPRoute","spec":{"rules":[{"matches":[{"headers":$headers}],"filters":[{"requestHeaderModifier":{"set":$headers}}]}]}}""")
    assertEquals(listOf("spec.rules[0].matches[0].headers[0].value", "spec.rules[0].filters[0].requestHeaderModifier.set[0].value"), paths(route))
  }

  @Test
  fun theYamlShowsAWordAndTheEditorPutsTheValueBack() {
    val shown = YamlView.render(live)
    assertTrue(shown, "<hidden, item 1.2>" in shown && "<hidden, item 1.3>" in shown && "value: info" in shown && "not-a-real" !in shown)
    assertTrue("behind Show", "not-a-real-one" in YamlView.render(live, redact = false))
    val text = YamlEdit.write(base)
    assertFalse(text, "not-a-real" in text)
    assertEquals(base, ok(YamlEdit.read(text, base)))
    assertEquals("moved", YamlEdit.clean(web(level, set("DB_PASSWORD", "not-a-real-two"), token)), ok(YamlEdit.read(text.replace("item 1.2", "item 1.3"), base)))
    assertEquals("under another such name", YamlEdit.clean(web(level, set("DB_SECRET", "not-a-real-one"), token)), ok(YamlEdit.read(text.replace("DB_PASSWORD", "DB_SECRET"), base)))
  }

  @Test
  fun aWordLeftUnderANameThatShowsItsValueIsRefused() {
    val text = YamlEdit.write(base)
    refused(text.replace("DB_PASSWORD", "DB_HOST"))
    refused(text.replace("DB_PASSWORD", "DB_HOST").replace("API_TOKEN", "API_HOST"))
    refused(text.replace("item 1.2", "item 1.1"))
    refused(text.replace("value: info", "value: <hidden, item 1.2>"))
  }

  @Test
  fun aTextThatOnlyMentionsTheWordIsSent() {
    fun notes(text: String) = YamlEdit.clean(obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"notes","namespace":"shop"},"data":{"a.md":"$text"}}"""))
    val before = notes("empty")
    fun read(text: String) = YamlEdit.read(YamlEdit.write(notes(text)), before)
    for (text in listOf("It reads <hidden, item 1.2> there.", "<hidden> is a word.", "<hidden-panel>")) assertEquals(notes(text), ok(read(text)))
    for (text in listOf("<hidden>", "<hidden, item 1.2>", "<hidden, new value>", "<hidden>\\n")) assertEquals(text, YamlProblem.Hidden, (read(text) as YamlRead.Bad).problem)
  }

  @Test
  fun theCopyKubectlKeepsIsHiddenWithThem() {
    fun applied(obj: JsonObject) = JsonObject(obj + ("metadata" to JsonObject(obj.getValue("metadata").jsonObject + ("annotations" to JsonObject(mapOf(YamlView.LAST_APPLIED to JsonPrimitive(obj.toString())))))))
    assertFalse("not-a-real" in YamlView.render(applied(live)))
    val moved = JsonObject(web(level) + ("metadata" to applied(live).getValue("metadata")))
    assertTrue("the value is in the copy alone", YamlView.hides(moved) && "not-a-real" !in YamlView.render(moved))
    assertFalse(YamlView.hides(applied(web(level))))
  }

  @Test
  fun aChangeIsSentButNotShown() {
    val edited = ok(YamlEdit.read(YamlEdit.write(base).replace(Regex("\"?<hidden, item 1.2>\"?"), "not-a-real-new"), base))
    val patch = ObjectEdits.change(live, edited)
    assertTrue(patch.body, "not-a-real-new" in patch.body)
    assertFalse(patch.shown, "not-a-real" in patch.shown)
    val said = YamlEdit.diff(live, edited).joinToString("\n") { it.text }
    assertTrue(said, "<hidden, new value>" in said && "not-a-real" !in said)
    val more = ObjectEdits.change(live, YamlEdit.clean(web(level, password, token, set("S3_SECRET", "not-a-real-new"))))
    assertTrue(more.shown, "S3_SECRET" in more.shown && JsonPatch.MASK in more.shown && "not-a-real" !in more.shown)
  }

  @Test
  fun aContainerAddedWholeHidesItsCredentialsOnly() {
    val sidecar = """{"name":"proxy","image":"envoy","env":[$level,$password]}"""
    val now = obj("""{"kind":"Pod","metadata":{"name":"a","resourceVersion":"41"},"spec":{"containers":[]}}""")
    val shown = ObjectEdits.change(now, obj("""{"kind":"Pod","metadata":{"name":"a"},"spec":{"containers":[$sidecar]}}""")).shown
    assertTrue(shown, listOf("envoy", "LOG_LEVEL", "info", "DB_PASSWORD", JsonPatch.MASK).all { it in shown } && "not-a-real" !in shown)
  }

  @Test
  fun aRequestShowsNone() {
    val edit = ObjectEdits.patch(live, ObjectEdit.Env("web", "DB_PASSWORD", "not-a-real-new"))
    assertTrue(edit.body, "not-a-real-new" in edit.body)
    val sent = Sent("PATCH", "/a", edit.shown).body.orEmpty()
    assertTrue(sent, "DB_PASSWORD" in sent && JsonPatch.MASK in sent && "not-a-real" !in sent)
    val rollback = Sent("PATCH", "/a", """[{"op":"replace","path":"/spec/template","value":${live.getValue("spec").jsonObject.getValue("template")}}]""").body.orEmpty()
    assertTrue(rollback, "LOG_LEVEL" in rollback && "not-a-real" !in rollback)
    val plain = "[\n  {\"op\":\"replace\",\"path\":\"/spec/replicas\",\"value\":2}\n]"
    assertEquals("as it is laid out", plain, Sent("PATCH", "/a", plain).body)
  }

  @Test
  fun aCopyAsksForTheValue() {
    val copy = YamlEdit.write(YamlCreate.duplicate(live))
    assertFalse(copy, "not-a-real" in copy)
    assertEquals(CreateProblem.Yaml(YamlProblem.Hidden), (YamlCreate.read(copy, null, "shop") as CreateRead.Bad).problem)
    assertEquals(listOf("env[1].value", "env[2].value"), InlineCredentials.unset(live).map { InlineCredentials.text(it).substringAfter("containers[0].") })
    assertFalse("not-a-real" in YamlCreate.shown(live))
  }

  @Test
  fun anObjectMadeAgainKeepsItsValues() {
    val gone = YamlCreate.duplicate(live, again = true)
    val text = YamlEdit.write(gone)
    assertTrue(text, "<hidden, item 1.2>" in text && "<hidden, item 1.3>" in text && "not-a-real" !in text)
    val made = (YamlCreate.read(text, null, "shop", gone) as CreateRead.Ok).objects.single().obj
    assertEquals(gone, made)
    assertFalse("not-a-real" in YamlCreate.shown(made))
    assertTrue("beside another object", YamlCreate.read("$text---\napiVersion: v1\nkind: Namespace\nmetadata:\n  name: shop\n", null, "shop", gone) is CreateRead.Ok)
    for (bad in listOf(YamlCreate.read(text, null, "shop"), YamlCreate.read(text.replace("DB_PASSWORD", "DB_HOST"), null, "shop", gone))) {
      assertEquals(CreateProblem.Yaml(YamlProblem.Hidden), (bad as CreateRead.Bad).problem)
    }
  }

  @Test
  fun aYamlBeingTypedShowsOneInAnyOrderOfItsFields() {
    val shown =
      listOf(
        "- value: abc\n  name: DB_PASSWORD",
        """[{"value": "abc", "name": "DB_PASSWORD"}]""",
        "- name: DB_PASSWORD # of the shop\n  value: abc",
        "- name: DB_PASSWORD\n  # of the shop\n  value: abc",
        "httpHeaders:\n- name: Authorization\n  value: Basic abc",
        "headers:\n- name: Authorization\n  type: Exact\n  value: Basic abc",
        "headers:\n- value: Basic abc\n  type: Exact\n  name: Authorization",
      )
    for (text in shown) assertTrue(text, InlineCredentials.mayShow(text))
    val plain =
      listOf(
        "- name: LOG_LEVEL\n  value: info\n- name: DB_PASSWORD\n  valueFrom:\n    secretKeyRef:\n      name: db\n      key: password",
        "- value: <hidden, item 1.2>\n  name: DB_PASSWORD",
        """[{"name": "LOG_LEVEL", "value": "info"}, {"name": "DB_PASSWORD", "valueFrom": {}}]""",
        "httpHeaders:\n- name: Authorization\n  value: <hidden, item 1.1>",
        "httpHeaders:\n- name: X-Team\n  value: shop",
      )
    for (text in plain) assertFalse(text, InlineCredentials.mayShow(text))
  }

  @Test
  fun aYamlBeingTypedShowsOneByItsName() {
    for (text in listOf("env:\n- name: DB_PASSWORD\n  value: abc", """env: [{"name": "DB_PASSWORD", "value": "abc"}]""", "- {name: api-token, value: abc}")) assertTrue(text, InlineCredentials.mayShow(text))
    for (text in listOf("- name: DB_PASSWORD\n  value: <hidden, item 1.2>", "- name: DB_PASSWORD\n  value: \"\"", "- name: DB_PASSWORD\n  valueFrom: {}", "- name: LOG_LEVEL\n  value: info")) assertFalse(text, InlineCredentials.mayShow(text))
  }
}
