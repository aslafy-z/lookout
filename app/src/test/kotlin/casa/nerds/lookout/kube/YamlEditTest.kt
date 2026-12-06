package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlEditTest {

  private fun obj(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject

  private val configMap =
    obj(
      """
      {"apiVersion":"v1","kind":"ConfigMap",
       "metadata":{"name":"site","namespace":"web","uid":"u-1","resourceVersion":"41","generation":3,"creationTimestamp":"2026-01-01T00:00:00Z",
         "selfLink":"/x","deletionTimestamp":"2026-02-01T00:00:00Z","deletionGracePeriodSeconds":30,
         "labels":{"app":"site"},"annotations":{"note":"kept"},"finalizers":["example.com/hold"],
         "ownerReferences":[{"kind":"Deployment","name":"site","uid":"u-0"}],
         "managedFields":[{"manager":"kubectl"}]},
       "data":{"greeting":"hello","nginx.conf":"server {\n  listen 80;\n}\n"},
       "status":{"observed":1}}
      """
    )

  private val base = YamlEdit.clean(configMap)

  private fun ok(text: String) = (YamlEdit.read(text, base) as YamlRead.Ok).obj

  private fun bad(text: String) = YamlEdit.read(text, base) as YamlRead.Bad

  @Test
  fun theTextLeavesOutWhatTheServerOwnsAndKeepsTheRest() {
    assertEquals(
      """
      apiVersion: v1
      kind: ConfigMap
      metadata:
        name: site
        namespace: web
        labels:
          app: site
        annotations:
          note: kept
        finalizers:
        - example.com/hold
        ownerReferences:
        - kind: Deployment
          name: site
          uid: u-0
      data:
        greeting: hello
        nginx.conf: |
          server {
            listen 80;
          }

      """.trimIndent(),
      YamlEdit.text(configMap),
    )
  }

  @Test
  fun theTextReadsBackAsTheObjectItWasWrittenFrom() {
    assertEquals(base, ok(YamlEdit.text(configMap)))
  }

  @Test
  fun everyKindOfValueSurvivesWritingAndReading() {
    val tricky =
      buildJsonObject {
        put("apiVersion", "v1")
        put("kind", "ConfigMap")
        put("metadata", buildJsonObject { put("name", "site"); put("namespace", "web") })
        put(
          "data",
          buildJsonObject {
            listOf(
                "", " ", "true", "True", "no", "null", "~", "12", "1.5", "1e3", "0x1F", "012", "-c", "--flag=1", "- item", "a: b", "a #b", "#x", "key:", "busybox:stable", "10.0.0.1", "100m", "1Gi",
                "{json}", "[list]", "*star", "&and", "!bang", "%pct", "@at", "`tick", "'single'", "\"double\"", "back\\slash", "tab\there", "é ü 日本", "---", "? q", "a,b", ".hidden", "/path/x",
                "one\ntwo", "one\ntwo\n", "one\ntwo\n\n", "one\n\ntwo\n", " lead\nx\n", "trail \nx\n", "\n", "\nx", "x\r\ny", "  \n", "# not a comment\nkey: value\n",
              )
              .forEachIndexed { i, s -> put("k$i", s) }
            put("weird key: #", "v")
            put("123", "numeric key")
          },
        )
        put("n", 3)
        put("big", KubeClient.json.parseToJsonElement("12345678901234567890"))
        put("f", 1.5)
        put("yes", true)
        put("none", JsonNull)
        put("empty", buildJsonObject {})
        put("list", obj("""{"l":[[1,2],[],{},{"a":{"b":[{"c":1,"d":["x"]}]}},null,"s"]}""")["l"]!!)
      }
    val text = YamlEdit.write(tricky)
    assertEquals(text, tricky, (YamlEdit.read(text, YamlEdit.clean(tricky)) as YamlRead.Ok).obj)
  }

  @Test
  fun typedScalarsAreTypedAndQuotedOnesAreStrings() {
    val read = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  namespace: web\nspec:\n  a: 3\n  b: \"3\"\n  c: true\n  d: 'true'\n  e:\n  f: ~\n  g: 1.50\n  h: yes\n  i: |\n    4\n  j: [1, \"2\", x]\n  k: {a: 1}\n")
    assertEquals(obj("""{"a":3,"b":"3","c":true,"d":"true","e":null,"f":null,"g":1.50,"h":"yes","i":"4\n","j":[1,"2","x"],"k":{"a":1}}"""), read["spec"])
  }

  @Test
  fun serverOwnedFieldsPastedInAreDropped() {
    val read = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  namespace: web\n  resourceVersion: \"7\"\n  uid: other\n  managedFields: []\ndata:\n  a: b\nstatus:\n  x: 1\n")
    assertEquals(obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"site","namespace":"web"},"data":{"a":"b"}}"""), read)
  }

  @Test
  fun aSyntaxErrorIsPointedAtItsLine() {
    val error = bad("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n   namespace: web\ndata: {}\n")
    assertEquals(5, error.line)
    assertTrue(error.problem is YamlProblem.Syntax)
    assertFalse((error.problem as YamlProblem.Syntax).message.contains('\n'))
  }

  @Test
  fun otherThingsThatAreNotYamlHaveALineToo() {
    assertEquals(4, bad("apiVersion: v1\nkind: ConfigMap\ndata:\n\tgreeting: hi\n").line)
    assertEquals(3, bad("apiVersion: v1\nkind: ConfigMap\nkind: Secret\n").line)
    // A quote left open is found where the text ends.
    assertEquals(5, bad("apiVersion: v1\nkind: ConfigMap\ndata: \"open\nmetadata: {}\n").line)
    assertTrue(bad("").problem is YamlProblem.Syntax)
  }

  @Test
  fun aDocumentThatIsNotAnObjectIsRefused() {
    assertEquals(YamlRead.Bad(1, YamlProblem.NotAnObject), YamlEdit.read("- a\n- b\n", base))
    assertEquals(YamlRead.Bad(1, YamlProblem.NotAnObject), YamlEdit.read("just text\n", base))
  }

  @Test
  fun theObjectKeepsItsKindNameAndNamespace() {
    val text = YamlEdit.text(configMap)
    assertEquals(YamlRead.Bad(2, YamlProblem.Identity("kind", "ConfigMap")), YamlEdit.read(text.replace("kind: ConfigMap", "kind: Service"), base))
    assertEquals(YamlRead.Bad(4, YamlProblem.Identity("metadata.name", "site")), YamlEdit.read(text.replace("name: site\n  namespace", "name: other\n  namespace"), base))
    assertEquals(YamlRead.Bad(5, YamlProblem.Identity("metadata.namespace", "web")), YamlEdit.read(text.replace("namespace: web", "namespace: prod"), base))
    // A field taken out is reported where what held it starts.
    assertEquals(YamlRead.Bad(4, YamlProblem.Identity("metadata.namespace", "web")), YamlEdit.read(text.replace("  namespace: web\n", ""), base))
    assertEquals(YamlRead.Bad(1, YamlProblem.Identity("apiVersion", "v1")), YamlEdit.read(text.replace("apiVersion: v1\n", ""), base))
  }

  @Test
  fun theBodyCarriesTheVersionReadAndTheStatus() {
    val edited = ok(YamlEdit.text(configMap).replace("greeting: hello", "greeting: bonjour"))
    val body = YamlEdit.body(configMap, base, edited)
    assertEquals(JsonPrimitive("41"), body["metadata"]!!.jsonObject["resourceVersion"])
    assertEquals(configMap["status"], body["status"])
    assertEquals(JsonPrimitive("bonjour"), body["data"]!!.jsonObject["greeting"])
    assertNull(body["metadata"]!!.jsonObject["managedFields"])
    assertNull(body["metadata"]!!.jsonObject["uid"])
  }

  @Test
  fun aStatusThatMovedIsNotAChangeAndItsVersionIsTheOneSent() {
    val later = JsonObject(configMap + ("status" to obj("""{"observed":2}""")) + ("metadata" to JsonObject(configMap["metadata"]!!.jsonObject + ("resourceVersion" to JsonPrimitive("57")) + ("generation" to JsonPrimitive(4)))))
    val body = YamlEdit.body(later, base, base)
    assertEquals(JsonPrimitive("57"), body["metadata"]!!.jsonObject["resourceVersion"])
    assertEquals(later["status"], body["status"])
  }

  @Test
  fun anObjectEditedMeanwhileIsRefused() {
    val later = JsonObject(configMap + ("data" to obj("""{"greeting":"hola"}""")))
    assertThrows(ObjectChangedException::class.java) { YamlEdit.body(later, base, base) }
  }

  @Test
  fun aSecretIsNeverOpenedAsYaml() {
    assertFalse(YamlEdit.editable("", "Secret"))
    assertTrue(YamlEdit.editable("", "ConfigMap"))
    assertTrue(YamlEdit.editable("external-secrets.io", "Secret"))
    val secret = obj("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"s","resourceVersion":"1"},"data":{"k":"dg=="}}""")
    assertThrows(IllegalArgumentException::class.java) { YamlEdit.body(secret, YamlEdit.clean(secret), YamlEdit.clean(secret)) }
  }

  @Test
  fun theDiffShowsOnlyChangedLinesUnderWhereTheyAre() {
    val after = JsonObject(configMap + ("data" to obj("""{"greeting":"bonjour","nginx.conf":"server {\n  listen 8080;\n}\n"}""")) + ("status" to obj("""{"observed":9}""")))
    val diff = YamlEdit.diff(configMap, after)
    assertEquals(
      listOf(
        DiffLine(DiffMark.REMOVED, "  greeting: hello"),
        DiffLine(DiffMark.ADDED, "  greeting: bonjour"),
        DiffLine(DiffMark.REMOVED, "      listen 80;"),
        DiffLine(DiffMark.ADDED, "      listen 8080;"),
      ),
      diff.filter { it.mark == DiffMark.REMOVED || it.mark == DiffMark.ADDED },
    )
    assertEquals(DiffLine(DiffMark.WHERE, "data"), diff.first())
    // The top of the object is far from the change: folded away.
    assertFalse(diff.any { it.text == "kind: ConfigMap" })
    assertTrue(YamlEdit.diff(configMap, JsonObject(configMap + ("status" to JsonNull))).isEmpty())
  }
}
