package casa.nerds.lookout.kube

import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The credentials among the values of a chart typed in an object: a word each in its YAML, put back by the editor. */
class ChartValuesTest {
  private val at = listOf("spec", "source", "helm", "values")

  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun app(values: String, field: String = "values"): JsonObject =
    obj(
      """{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"name":"web","namespace":"apps","resourceVersion":"41"},
         "spec":{"source":{"repoURL":"https://charts.example.com","chart":"web","helm":{"$field":${JsonPrimitive(values)}}}}}"""
    )

  private fun release(values: String): JsonObject =
    obj("""{"apiVersion":"helm.toolkit.fluxcd.io/v2","kind":"HelmRelease","metadata":{"name":"web","namespace":"apps","resourceVersion":"41"},"spec":{"interval":"5m","values":$values}}""")

  private fun text(obj: JsonObject): String = (InlineCredentials.at(obj, at) as JsonPrimitive).content

  private fun ok(read: YamlRead): JsonObject = (read as YamlRead.Ok).obj

  private fun refused(text: String, base: JsonObject, written: JsonObject = base) = assertEquals(text, YamlProblem.Hidden, (YamlEdit.read(text, base, written) as? YamlRead.Bad)?.problem)

  /** Hides what [values] holds, and checks that it comes back as it was. */
  private fun hidden(values: String): String {
    val live = app(values)
    val shown = ChartValues.hidden(live)
    assertEquals(live, ChartValues.meant(shown, live, live))
    return text(shown)
  }

  @Test
  fun aWordStandsForEachInAnyStyle() {
    val values =
      """
      auth:
        # password: made-up-1
        password: made-up-2 # of the shop
        apiKey: &key made-up-3
        other: *key
        token: {{ .Values.token }}
        existingSecret: web-login
        passwordKey: admin
        secretToken: ""
      {{- if .Values.on }}
        secretKey: made-up-4
      {{- end }}
      env:
      - name: DB_PASSWORD
        value: made-up-2
      - value: made-up-5
        name: API_TOKEN
      - {name: OTHER_TOKEN, value: made-up-6}
      - name: LOG_LEVEL
        value: info
        password: 'it''s made up'
      config: '{"password":"made-up-7","level":"info"}'
      app.yaml: |
        db:
          password: made-up-8
          host: db
        all: ["a", {token: made-up-9,
          level: info}, "b"]
      app.json: |-
        {
          "password": "made-up-10",
          "port": 5432, "token": 123
        }
      tls:
        tls.key: |
          made
            up

          11
        tls.crt: public
      last:
        password:
          made-up-12
        secret: >-
          made
          up 13
      """
        .trimIndent()
    val shown =
      """
      auth:
        # password: <hidden, value 1>
        password: <hidden, value 2> # of the shop
        apiKey: &key <hidden, value 3>
        other: *key
        token: {{ .Values.token }}
        existingSecret: web-login
        passwordKey: admin
        secretToken: ""
      {{- if .Values.on }}
        secretKey: <hidden, value 4>
      {{- end }}
      env:
      - name: DB_PASSWORD
        value: <hidden, value 2>
      - value: <hidden, value 5>
        name: API_TOKEN
      - {name: OTHER_TOKEN, value: "<hidden, value 6>"}
      - name: LOG_LEVEL
        value: info
        password: '<hidden, value 7>'
      config: '{"password":"<hidden, value 8>","level":"info"}'
      app.yaml: |
        db:
          password: <hidden, value 9>
          host: db
        all: ["a", {token: "<hidden, value 10>",
          level: info}, "b"]
      app.json: |-
        {
          "password": "<hidden, value 11>",
          "port": 5432, "token": "<hidden, value 12>"
        }
      tls:
        tls.key: |
          <hidden, value 13>
        tls.crt: public
      last:
        password:
          <hidden, value 14>
        secret: >-
          <hidden, value 15>
      """
        .trimIndent()
    assertEquals(shown, hidden(values))
    assertEquals("password: <hidden>\nhost: db\n", hidden("password: made-up\nhost: db\n"))
    assertEquals("a quoted star is no alias", "password: \"<hidden>\"", hidden("password: \"*made-up\""))
  }

  @Test
  fun aTextWithoutOneIsAsItIs() {
    for (values in listOf("", "\n", "replicas: 2\n", "password: \"\"\n", "password:\n", "password: null", "secretName: web\ntokenTTL: 1h", "auth:\n  password: \${DB_PASSWORD}", "password: |", "a: {b: [", "}}", "a: }{ b: c")) {
      assertEquals(values, hidden(values))
      assertTrue(values, ChartValues.textPaths(app(values)).isEmpty())
    }
  }

  @Test
  fun theSameTextIsReadUnderEachOfItsNames() {
    for (field in listOf("values", "valuesContent", "valuesTemplate")) assertTrue(field, YamlView.hides(app("password: made-up", field)))
    assertFalse("a note", YamlView.hides(app("password: made-up", "releaseName")))
    val map = obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"web"},"data":{"values":"password: made-up"}}""")
    assertFalse("a key somebody chose", YamlView.hides(map))
  }

  private val values = "auth:\n  password: made-up-one\n  token: made-up-two\nlevel: info\n"
  private val live = app(values)
  private val base = YamlEdit.clean(live)

  @Test
  fun theRestIsEditedAroundIt() {
    val typed = YamlEdit.write(base)
    assertFalse(typed, "made-up" in typed)
    assertEquals(base, ok(YamlEdit.read(typed, base)))
    assertEquals(values.replace("info", "debug"), text(ok(YamlEdit.read(typed.replace("info", "debug"), base))))
    val moved = typed.replace("password: <hidden, value 1>", "# password: <hidden, value 1>").replace("level: info", "level: info\n        password: <hidden, value 1>")
    assertEquals(values.replace("password", "# password") + "password: made-up-one\n", text(ok(YamlEdit.read(moved, base))))
    val changed = ok(YamlEdit.read(typed.replace("<hidden, value 2>", "made-up-new"), base))
    assertEquals(values.replace("made-up-two", "made-up-new"), text(changed))
  }

  @Test
  fun aWordThatStandsForNothingIsRefused() {
    val typed = YamlEdit.write(base)
    refused(typed.replace("password: <hidden, value 1>", "host: <hidden, value 1>"), base)
    refused(typed.replace("<hidden, value 1>", "<hidden, value 2>"), base)
    refused(typed.replace("<hidden, value 1>", "<hidden, value 3>"), base)
    refused(typed.replace("<hidden, value 1>", "<hidden>"), base)
    refused(typed.replace("<hidden, value 1>", "a<hidden, value 1>"), base)
    refused(typed, YamlEdit.clean(app(values.replace("made-up-one", "made-up-since"))), written = base)
  }

  @Test
  fun aChangeIsSentButNotShown() {
    val edited = ok(YamlEdit.read(YamlEdit.write(base).replace("<hidden, value 2>", "made-up-new"), base))
    val said = YamlEdit.diff(live, edited).joinToString("\n") { it.text }
    assertTrue(said, "token: <hidden, new value>" in said && "made-up" !in said)
    val patch = ObjectEdits.change(live, edited)
    assertTrue(patch.body, "made-up-new" in patch.body)
    assertFalse(patch.shown, "made-up" in patch.shown)
    val sent = Sent("PATCH", "/a", """{"operation":{"sync":{"source":{"helm":{"values":${JsonPrimitive(values)}}}}}}""").body.orEmpty()
    assertTrue(sent, "level: info" in sent && JsonPatch.MASK in sent && "made-up" !in sent)
  }

  @Test
  fun aCopyAsksForThem() {
    val catalog = ApiCatalog(listOf(ApiKind(ResourceType("Application", "argoproj.io", "v1alpha1", "applications", namespaced = true), "application", emptyList())))
    val copy = YamlEdit.write(YamlCreate.duplicate(live))
    assertFalse(copy, "made-up" in copy)
    assertEquals(CreateProblem.Yaml(YamlProblem.Hidden), (YamlCreate.read(copy, catalog, "apps") as CreateRead.Bad).problem)
    assertTrue(InlineCredentials.unset(live).contains(at))
    assertFalse("made-up" in YamlCreate.shown(live))
    val gone = YamlCreate.duplicate(live, again = true)
    assertEquals(gone, (YamlCreate.read(YamlEdit.write(gone), catalog, "apps", gone) as CreateRead.Ok).objects.single().obj)
  }

  @Test
  fun aYamlBeingTypedShowsOne() {
    for (text in listOf("helm:\n  values: |\n    password: abc", "values:\n  password: abc", "set:\n  db.password: abc", "valuesObject: {password: abc")) assertTrue(text, InlineCredentials.mayShow(text))
    for (text in listOf("helm:\n  values: |\n    password: <hidden>", "values:\n  password: \"\"", "values:\n  level: info", "password: abc")) assertFalse(text, InlineCredentials.mayShow(text))
  }

  @Test
  fun aValueHeldAsAFieldHasAWordOfItsOwn() {
    val live = release("""{"level":"info","auth":{"password":"made-up-one","existingSecret":"web-login"},"env":[{"name":"API_TOKEN","value":"made-up-two"}],"port":5432}""")
    assertEquals(listOf("spec.values.auth.password", "spec.values.env[0].value"), InlineCredentials.paths(live).map { InlineCredentials.text(it) })
    val base = YamlEdit.clean(live)
    val typed = YamlEdit.write(base)
    assertTrue(typed, listOf("password: <hidden>", "existingSecret: web-login", "level: info").all { it in typed } && "made-up" !in typed)
    assertEquals(base, ok(YamlEdit.read(typed, base)))
    refused(typed.replace("password: <hidden>", "host: <hidden>"), base)
    val set = obj("""{"apiVersion":"helm.cattle.io/v1","kind":"HelmChart","metadata":{"name":"web"},"spec":{"set":{"db.password":"made-up","replicas":2}}}""")
    assertEquals(listOf(listOf("spec", "set", "db.password")), InlineCredentials.paths(set))
    val selector = obj("""{"kind":"Deployment","spec":{"terms":[{"key":"password","operator":"In","values":["a"]}]}}""")
    assertTrue("a list of values", InlineCredentials.paths(selector).isEmpty())
  }

  /** Whatever the tree and the way it is written: each credential is hidden, nothing else is, and the text comes back as it was. */
  @Test
  fun anyTreeHidesItsCredentialsOnly() {
    val random = Random(7)
    val said = listOf("%s", "%s with a space", "%s: colon", "%s # hash", "- %s", "%s\nsecond line", "%s\n\nafter: a blank\n", "  %s first", "{%s}", "it's %s", "say \"%s\"", "%s, comma", "\"%s", "'%s'", "*%s", "%s\\")
    val secret = listOf("password", "adminPassword", "apiKey", "tls.key", "DB_PASSWORD")
    val plain = listOf("host", "config", "passwordKey", "existingSecret", "secretName", "key")
    var count = 0
    fun value(kind: String): JsonElement = JsonPrimitive(said.random(random).format("$kind${count++}x"))
    fun tree(depth: Int): JsonElement =
      when (random.nextInt(if (depth > 3) 1 else 4)) {
        0 -> value("show")
        1 -> JsonArray(List(random.nextInt(4)) { if (random.nextBoolean()) JsonObject(mapOf("name" to JsonPrimitive("API_TOKEN"), "value" to value("hide"))) else JsonObject(mapOf("value" to value("show"), "name" to JsonPrimitive("LEVEL"))) })
        else -> JsonObject((1..random.nextInt(1, 6)).associate { if (random.nextInt(3) == 0) secret.random(random) to value("hide") else plain.random(random) to tree(depth + 1) })
      }
    val pretty = Json { prettyPrint = true }
    val hide = Regex("hide\\d+x")
    val show = Regex("show\\d+x")
    repeat(1500) {
      val values = JsonObject(mapOf("web" to tree(0), "password" to value("hide")))
      for (written in listOf(YamlWrite.text(values), values.toString(), pretty.encodeToString(JsonObject.serializer(), values))) {
        val shown = hidden(written)
        assertFalse("$written\n---\n$shown", hide.containsMatchIn(shown))
        assertEquals(written, show.findAll(written).map { it.value }.toList(), show.findAll(shown).map { it.value }.toList())
      }
    }
  }
}
