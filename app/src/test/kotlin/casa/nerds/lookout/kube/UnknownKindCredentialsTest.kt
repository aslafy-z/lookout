package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The credentials of an object of a kind Lookout does not know, told by their names wherever the object shows. */
class UnknownKindCredentialsTest {
  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun ok(read: YamlRead): JsonObject = (read as YamlRead.Ok).obj

  private fun paths(obj: JsonObject) = InlineCredentials.paths(obj).map { InlineCredentials.text(it) }

  private val login =
    obj(
      """{"apiVersion":"example.com/v1","kind":"Login","metadata":{"name":"web","namespace":"shop","resourceVersion":"41","labels":{"token":"blue"}},
          "spec":{"host":"db","password":"made-up-1","connection":{"user":"ada","password":"made-up-2","secretName":"db"},
            "users":[{"name":"ada","token":"made-up-3"},{"name":"bob","token":"made-up-4"}],"tokens":{"ci":"made-up-5"},
            "config":"token: made-up-6\nlevel: info\n","args":["--api-key=made-up-7","--level=info"],"mode":"fast"},
          "status":{"summary":{"pass":3},"adminPassword":"made-up-8","message":"password: not set"}}"""
    )
  private val base = YamlEdit.clean(login)
  private val catalog = ApiCatalog(listOf(ApiKind(ResourceType("Login", "example.com", "v1", "logins", namespaced = true), "login", emptyList())))

  @Test
  fun aFieldIsToldByItsNameAtAnyDepth() {
    assertEquals(
      listOf("spec.password", "spec.connection.password", "spec.users[0].token", "spec.users[1].token", "spec.tokens.ci", "status.adminPassword"),
      paths(login),
    )
    assertEquals(listOf("spec.config", "spec.args[0]"), ChartValues.textPaths(login).map { InlineCredentials.text(it) })
    assertEquals(listOf("password", "data.apiKey"), paths(obj("""{"apiVersion":"example.com/v1","kind":"Login","metadata":{},"password":"a","data":{"apiKey":"b","size":3}}""")))
  }

  @Test
  fun aKindLookoutKnowsKeepsItsOwnRule() {
    val spec = """"metadata":{},"spec":{"data":[{"secretKey":"password","remoteRef":{"key":"db"}}]}"""
    assertEquals(emptyList<String>(), paths(obj("""{"apiVersion":"external-secrets.io/v1","kind":"ExternalSecret",$spec}""")))
    assertEquals("the same name in another group", listOf("spec.data[0].secretKey"), paths(obj("""{"apiVersion":"example.com/v1","kind":"ExternalSecret",$spec}""")))
    assertEquals(emptyList<String>(), paths(obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{},"data":{"password":"a"}}""")))
    val definition = """{"apiVersion":"apiextensions.k8s.io/v1","kind":"CustomResourceDefinition","metadata":{},"spec":{"properties":{"tokens":{"type":"object"}}}}"""
    assertEquals(emptyList<String>(), paths(obj(definition)))
  }

  @Test
  fun theYamlHasAWordForEach() {
    assertTrue(YamlView.hides(login))
    val yaml = YamlView.render(login)
    assertFalse(yaml, "made-up" in yaml)
    assertTrue(yaml, listOf("secretName: db", "level: info", "--level=info", "pass: 3", "password: not set", "token: blue").all { it in yaml })
    assertTrue("behind Show", "made-up-2" in YamlView.render(login, redact = false))
  }

  @Test
  fun thePageHasDotsForAFieldAndAWordForWhatIsNested() {
    val rows = PlainFields.page(login)?.values.orEmpty()
    assertEquals(listOf("host", "password", "connection", "users", "tokens", "config", "args", "mode"), rows.map { it.key })
    assertEquals(listOf("password" to "made-up-1"), rows.filter { it.hidden }.map { it.key to it.value })
    val others = rows.filterNot { it.hidden }.joinToString("\n") { it.value.orEmpty() }
    assertFalse(others, "made-up" in others)
    assertTrue(others, listOf("user: ada", "secretName: db", "name: bob", "level: info", "fast").all { it in others })
  }

  @Test
  fun theEditorPutsEachBack() {
    val typed = YamlEdit.write(base)
    assertFalse(typed, "made-up" in typed)
    assertEquals(base, ok(YamlEdit.read(typed, base)))
    val moved = ok(YamlEdit.read(typed.replace("mode: fast", "mode: slow"), base))
    assertEquals(InlineCredentials.at(base, listOf("spec", "config")), InlineCredentials.at(moved, listOf("spec", "config")))
    for (text in listOf(typed.replace("mode: fast", "mode: \"<hidden>\""), typed.replace("level: info", "level: <hidden, value 1>")))
      assertEquals(text, YamlProblem.Hidden, (YamlEdit.read(text, base) as? YamlRead.Bad)?.problem)
  }

  @Test
  fun aRequestIsSentWholeAndShownWithout() {
    val edited = ok(YamlEdit.read(YamlEdit.write(base).replace("<hidden, item 1>", "made-up-new").replace("host: db", "host: other"), base))
    val patch = ObjectEdits.change(login, edited)
    assertTrue(patch.body, "made-up-new" in patch.body && "other" in patch.body)
    assertFalse(patch.shown, "made-up" in patch.shown)
    val said = YamlEdit.diff(login, edited).joinToString("\n") { it.text }
    assertFalse(said, "made-up" in said)
    val created = YamlCreate.shown(login)
    assertFalse(created, "made-up" in created)
    val sent = Sent("POST", "/apis/example.com/v1/logins", login.toString()).body.orEmpty()
    assertTrue(sent, JsonPatch.MASK in sent && "made-up" !in sent && "fast" in sent)
  }

  @Test
  fun aCopyAsksForThem() {
    val copy = YamlEdit.write(YamlCreate.duplicate(login))
    assertFalse(copy, "made-up" in copy)
    assertEquals(CreateProblem.Yaml(YamlProblem.Hidden), (YamlCreate.read(copy, catalog, "shop") as CreateRead.Bad).problem)
  }

  @Test
  fun aYamlBeingTypedShowsOne() {
    val head = "apiVersion: example.com/v1\nkind: Login\n"
    val shown = listOf("${head}spec:\n  password: abc", "${head}spec:\n  config: |\n    token: abc", """{"apiVersion": "example.com/v1", "kind": "Login", "spec": {"password": "abc"}}""", "spec:\n  password: abc")
    for (text in shown) assertTrue(text, InlineCredentials.mayShow(text))
    val plain = listOf("${head}spec:\n  password: \"<hidden>\"", "${head}spec:\n  secretName: abc", "apiVersion: external-secrets.io/v1\nkind: ExternalSecret\nspec:\n  data:\n  - secretKey: password")
    for (text in plain) assertFalse(text, InlineCredentials.mayShow(text))
  }
}
