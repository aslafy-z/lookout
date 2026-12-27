package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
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
  fun aStringABlockOrAReaderWouldChangeIsQuoted() {
    val strings =
      listOf(
        // A block takes its indent from its first line that is not empty.
        "\n  x\n", "\n\n  x\ny\n", "\n x", "\tall:\n\techo\n", "\n\tx\n",
        // Characters with no shape: a reader refuses some and takes others for a line break.
        "a\u0085b", "a\u0085b\nc\n", "a\u2028b", "a\u2028b\nc\n", "a\u2029b\nc\n", "\ufeffbom", "\ufeffbom\nx\n", "bom\ufeff", "esc\u001b[0m\nx\n", "del\u007f\nx\n", "a\u009cb", "a\uffffb", "a\ufffe\nb\n",
        // A number to a reader that takes `_` in one.
        "5e_7", "1E_1", "1e1_0",
        // What a block does carry.
        "x\n\ty\n", "a\u00a0b\nc\u00a0\n", "🎉\n🎉\n", "---\nkind: X\n", "...\nx\n", "%YAML 1.2\nx\n", "'\n\"\n", "a\n#\n",
      )
    fun holding(s: String) = buildJsonObject {
      put("apiVersion", "v1")
      put("kind", "ConfigMap")
      put("metadata", buildJsonObject { put("name", "site"); put("namespace", "web") })
      put("data", buildJsonObject { put("k", s); put(s, "key") })
    }
    val changed = strings.filter { s -> holding(s).let { runCatching { (YamlEdit.read(YamlEdit.write(it), it) as? YamlRead.Ok)?.obj }.getOrNull() != it } }
    assertEquals(emptyList<String>(), changed.map { JsonPrimitive(it).toString() })
  }

  @Test
  fun quotesCountAfterAnEmojiOnTheLine() {
    val read = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  namespace: web\nspec:\n  \"🏠 home\": \"true\"\n  j: {\"🏠🏠\": \"0755\", \"b\": 'no', \"c\": 7}\n")
    assertEquals(obj("""{"🏠 home":"true","j":{"🏠🏠":"0755","b":"no","c":7}}"""), read["spec"])
  }

  @Test
  fun typedScalarsAreTypedAndQuotedOnesAreStrings() {
    val read = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  namespace: web\nspec:\n  a: 3\n  b: \"3\"\n  c: true\n  d: 'true'\n  e:\n  f: ~\n  g: 1.50\n  h: yes\n  i: |\n    4\n  j: [1, \"2\", x]\n  k: {a: 1}\n")
    assertEquals(obj("""{"a":3,"b":"3","c":true,"d":"true","e":null,"f":null,"g":1.50,"h":true,"i":"4\n","j":[1,"2","x"],"k":{"a":1}}"""), read["spec"])
  }

  private fun spec(fields: String) = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  namespace: web\nspec:\n$fields")["spec"]!!.jsonObject

  /** What kubectl 1.37 made of each, asked with `kubectl label --local -o json`. */
  @Test
  fun aScalarWithoutQuotesIsWhatKubectlMakesOfIt() {
    val read =
      mapOf(
        "true" to listOf("y", "Y", "yes", "Yes", "YES", "on", "On", "ON", "TRUE"),
        "false" to listOf("n", "N", "no", "No", "NO", "off", "Off", "OFF", "False"),
        "null" to listOf("~", "Null", "NULL"),
        "493" to listOf("0755", "0o755", "0O755", "+0755", "493"),
        "-493" to listOf("-0755"),
        "31" to listOf("0x1F", "0X1f", "0x_1F"),
        "5" to listOf("0b101", "+5"),
        "7" to listOf("0_7", "007"),
        "8" to listOf("08"),
        "18" to listOf("018"),
        "0" to listOf("00", "-0"),
        "1000" to listOf("1_000", "1e3", "1E3", "1e+3"),
        "1" to listOf("1.", "1.0"),
        "0.5" to listOf(".5", "+.5"),
        "-0.5" to listOf("-.5"),
        "755.5" to listOf("0755.5"),
        "10.5" to listOf("1_0.5"),
        "18446744073709551615" to listOf("18446744073709551615"),
      )
    for ((expected, written) in read) for (w in written) assertEquals(w, KubeClient.json.parseToJsonElement(expected), spec("  v: $w\n")["v"])
    for (s in listOf("yEs", "tRue", "nULL", "_1", "0x", "0o8", "0b2", "1e", "1e400", "0x1p4", "1:30", "1,000", "2001-01-01", "2001-12-14T21:59:43Z", "v1", "1.2.3", "100m")) assertEquals(s, JsonPrimitive(s), spec("  v: $s\n")["v"])
  }

  @Test
  fun quotesAndTagsSayWhatAScalarIs() {
    assertEquals(obj("""{"a":"no","b":"on","c":"0755","d":"no","e":"0755","f":12,"g":true,"h":"yes\n"}"""), spec("  a: \"no\"\n  b: 'on'\n  c: \"0755\"\n  d: !!str no\n  e: !!str 0755\n  f: !!int \"12\"\n  g: !!bool \"yes\"\n  h: |\n    yes\n"))
  }

  @Test
  fun aKeyWithoutQuotesIsReadAsKubectlReadsIt() {
    assertEquals(obj("""{"true":"a","false":"b","493":"c","1.5":"d","off":"e","1000":"f","name":"g"}"""), spec("  on: a\n  no: b\n  0755: c\n  1.50: d\n  \"off\": e\n  1_000: f\n  name: g\n"))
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
  fun aCharacterYamlCannotHoldIsRefusedOnItsLineWhereverItIs() {
    val refused =
      listOf(0x00, 0x01, 0x08, 0x0B, 0x0C, 0x1B, 0x1F) + // C0 controls but tab, line feed and carriage return
        listOf(0x7F) + // DEL
        listOf(0x80, 0x81, 0x9F) + // C1 controls but NEL
        listOf(0xD800, 0xDBFF, 0xDC00, 0xDFFF) + // a surrogate alone
        listOf(0xFFFE, 0xFFFF) // noncharacters
    val places = listOf("data:\n  greeting: h%sllo\n", "data:\n  greeting: \"h%sllo\"\n", "data:\n  greeting: |\n    h%sllo\n", "data: {}\n# h%sllo\n", "data:\n  h%sllo: x\n", "data:\n  😀: 😀%s\n")
    for (c in refused) {
      val s = c.toChar().toString()
      for (place in places) {
        val text = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  namespace: web\n" + place.replace("%s", s)
        val expected = 6 + place.substringBefore("%s").count { it == '\n' }
        val read = runCatching { YamlEdit.read(text, base) }.getOrElse { throw AssertionError("U+%04X in %s escaped as %s".format(c, place, it), it) }
        assertEquals("U+%04X in %s".format(c, place), YamlRead.Bad(expected, YamlProblem.Character(c)), read)
      }
    }
  }

  @Test
  fun lineBreaksAndSpacesYamlAllowsReadBackUnchanged() {
    for (c in listOf(0x85, 0xA0, 0x2028, 0x2029, 0xFEFF, 0x1F600)) {
      val s = String(Character.toChars(c))
      val text = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  namespace: web\ndata:\n  greeting: \"h${s}llo\"\n"
      assertEquals("U+%04X".format(c), JsonPrimitive("h${s}llo"), ok(text)["data"]!!.jsonObject["greeting"])
    }
  }

  @Test
  fun whatTheParserRefusesWithoutALineIsRefusedToo() {
    // A YAML version the parser does not read, a text past its size limit, lists nested past the stack.
    val version = YamlEdit.read("%YAML 2.0\n---\napiVersion: v1\n", base) as YamlRead.Bad
    assertNull(version.line)
    assertTrue(version.problem is YamlProblem.Unreadable)
    val big = YamlEdit.read("data:\n  a: |\n" + "    x\n".repeat(800_000), base) as YamlRead.Bad
    assertTrue(big.problem is YamlProblem.Unreadable)
    assertEquals(YamlRead.Bad(null, YamlProblem.TooDeep), YamlEdit.read("data: " + "[".repeat(20_000) + "]".repeat(20_000) + "\n", base))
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
  fun thePatchHoldsTheVersionReadAndTouchesOnlyWhatTheTextChanged() {
    val edited = ok(YamlEdit.text(configMap).replace("greeting: hello", "greeting: bonjour").replace("    note: kept\n", "    note: kept\n    example.com/owner: me\n"))
    val patch = YamlEdit.patch(configMap, base, edited)
    assertTrue(patch.json)
    assertEquals(
      """
      [
        {"op":"test","path":"/metadata/resourceVersion","value":"41"},
        {"op":"add","path":"/metadata/annotations/example.com~1owner","value":"me"},
        {"op":"replace","path":"/data/greeting","value":"bonjour"}
      ]
      """.trimIndent(),
      patch.body,
    )
    assertEquals(patch.body, patch.shown)
  }

  @Test
  fun whatTheServerOwnsIsNeverSent() {
    // Pasted back in or taken out of the text, the status and the server's metadata are in no operation.
    val text = YamlEdit.text(configMap).replace("greeting: hello", "greeting: bonjour").replace("kind: ConfigMap\n", "kind: ConfigMap\nstatus:\n  observed: 7\n")
    val pasted = text.replace("metadata:\n  name: site\n", "metadata:\n  name: site\n  uid: other\n  resourceVersion: \"1\"\n  generation: 9\n  creationTimestamp: null\n  managedFields: []\n")
    assertEquals(YamlRead.Ok(base), YamlEdit.read(pasted.replace("bonjour", "hello"), base))
    val edited = ok(pasted)
    val body = YamlEdit.patch(configMap, base, edited).body
    assertEquals(4, body.lines().size)
    assertTrue(body.contains("""{"op":"replace","path":"/data/greeting","value":"bonjour"}"""))
  }

  @Test
  fun aTextThatChangesNothingIsRefused() {
    val e = assertThrows(IllegalStateException::class.java) { YamlEdit.patch(configMap, base, base) }
    assertEquals("Nothing differs from the object as it is now: there is nothing to send.", e.en())
  }

  @Test
  fun aStatusThatMovedIsNotAChangeAndItsVersionIsTheOneTested() {
    val later = JsonObject(configMap + ("status" to obj("""{"observed":2}""")) + ("metadata" to JsonObject(configMap["metadata"]!!.jsonObject + ("resourceVersion" to JsonPrimitive("57")) + ("generation" to JsonPrimitive(4)))))
    val edited = ok(YamlEdit.text(configMap).replace("greeting: hello", "greeting: bonjour"))
    assertEquals("""  {"op":"test","path":"/metadata/resourceVersion","value":"57"},""", YamlEdit.patch(later, base, edited).body.lines()[1])
  }

  @Test
  fun anObjectEditedMeanwhileIsRefused() {
    val later = JsonObject(configMap + ("data" to obj("""{"greeting":"hola"}""")))
    assertThrows(ObjectChangedException::class.java) { YamlEdit.patch(later, base, base) }
  }

  /** An Argo CD Application with [annotations] and the revision it follows. */
  private fun application(annotations: String?, revision: String = "main", more: String = "") =
    obj(
      """{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"name":"site","namespace":"argocd","resourceVersion":"41"${annotations?.let { ""","annotations":$it""" }.orEmpty()}},
      "spec":{"source":{"targetRevision":"$revision","path":"site"},"project":"default"}$more}"""
    )

  @Test
  fun whatAControllerChangedElsewhereGoesAlongWithTheEdit() {
    val refresh = """{"argocd.argoproj.io/refresh":"hard"}"""
    // Opened during a hard refresh, sent once Argo CD took its annotation away, and the other way round.
    for ((then, later) in listOf(refresh to null, null to refresh)) {
      val opened = YamlEdit.clean(application(then))
      val edited = YamlEdit.clean(application(then, "v2"))
      val now = application(later)
      assertTrue(YamlEdit.fits(YamlEdit.clean(now), opened, edited))
      assertEquals(
        """
        [
          {"op":"test","path":"/metadata/resourceVersion","value":"41"},
          {"op":"replace","path":"/spec/source/targetRevision","value":"v2"}
        ]
        """.trimIndent(),
        YamlEdit.patch(now, opened, edited).body,
      )
    }
  }

  @Test
  fun anAnnotationAddedBesideOneThatWentAwayIsAddedAlone() {
    val opened = YamlEdit.clean(application("""{"argocd.argoproj.io/refresh":"hard"}"""))
    val edited = YamlEdit.clean(application("""{"argocd.argoproj.io/refresh":"hard","owner":"me"}"""))
    assertEquals("""  {"op":"add","path":"/metadata/annotations","value":{"owner":"me"}}""", YamlEdit.patch(application(null), opened, edited).body.lines()[2])
  }

  @Test
  fun aSyncThatEndedMeanwhileIsNotAskedAgain() {
    val opened = YamlEdit.clean(application(null, more = ""","operation":{"sync":{}}"""))
    val edited = YamlEdit.clean(application(null, "v2", ""","operation":{"sync":{}}"""))
    assertFalse(YamlEdit.patch(application(null), opened, edited).body.contains("operation"))
  }

  @Test
  fun aValueChangedOnBothSidesIsRefusedAndTheTextMayWinOverItAlone() {
    val opened = YamlEdit.clean(application(null))
    val edited = YamlEdit.clean(application(null, "v2"))
    val later = application("""{"note":"theirs"}""", "v1")
    val live = YamlEdit.clean(later)
    assertFalse(YamlEdit.fits(live, opened, edited))
    assertThrows(ObjectChangedException::class.java) { YamlEdit.patch(later, opened, edited) }
    val held = YamlEdit.won(live, opened, edited)
    assertTrue(YamlEdit.fits(live, held, edited))
    assertEquals(
      """
      [
        {"op":"test","path":"/metadata/resourceVersion","value":"41"},
        {"op":"replace","path":"/spec/source/targetRevision","value":"v2"}
      ]
      """.trimIndent(),
      YamlEdit.patch(later, held, edited).body,
    )
  }

  @Test
  fun aListChangedOnBothSidesIsRefused() {
    fun list(vararg items: String) = JsonObject(configMap + ("items" to obj("""{"l":[${items.joinToString { "\"$it\"" }}]}""")["l"]!!))
    val opened = YamlEdit.clean(list("a"))
    assertThrows(ObjectChangedException::class.java) { YamlEdit.patch(list("a", "b"), opened, YamlEdit.clean(list("a", "c"))) }
  }

  @Test
  fun anEditTheClusterHoldsAlreadyIsNotSentAgain() {
    val later = application(null, "v2")
    assertThrows(ObjectChangedException::class.java) { YamlEdit.patch(later, YamlEdit.clean(application(null)), YamlEdit.clean(later)) }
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
