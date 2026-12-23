package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlViewTest {

  private fun obj(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject

  /** [text] read as the editor reads it. */
  private fun read(text: String, base: JsonObject): JsonObject =
    when (val read = YamlEdit.read(text, base)) {
      is YamlRead.Ok -> read.obj
      is YamlRead.Bad -> throw AssertionError("line ${read.line}: ${read.problem}\n" + read.line?.let { text.split('\n').getOrNull(it - 1) }.orEmpty())
    }

  private fun configMap(vararg data: Pair<String, String>) =
    buildJsonObject {
      put("apiVersion", "v1")
      put("kind", "ConfigMap")
      put("metadata", buildJsonObject { put("name", "site"); put("namespace", "web") })
      put("data", JsonObject(data.associate { (k, v) -> k to JsonPrimitive(v) }))
    }

  /** The lines of the `data` of a ConfigMap that holds [value] under `k`, without their indent. */
  private fun shown(value: String): String = YamlView.render(configMap("k" to value)).substringAfter("\ndata:\n").split('\n').joinToString("\n") { it.removePrefix("  ") }

  @Test
  fun aStringOfSeveralLinesIsALiteralBlock() {
    assertEquals(
      """
      apiVersion: v1
      kind: ConfigMap
      metadata:
        name: site
        namespace: web
      data:
        oauth2_proxy.cfg: |
          email_domains = [ "*" ]
          upstreams = [ "file:///dev/null" ]
        last: one

      """.trimIndent(),
      YamlView.render(configMap("oauth2_proxy.cfg" to "email_domains = [ \"*\" ]\nupstreams = [ \"file:///dev/null\" ]\n", "last" to "one")),
    )
  }

  @Test
  fun theBlockSaysHowTheStringEnds() {
    assertEquals("k: |\n  a\n  b\n", shown("a\nb\n"))
    assertEquals("k: |-\n  a\n  b\n", shown("a\nb"))
    assertEquals("k: |+\n  a\n  b\n\n\n", shown("a\nb\n\n\n"))
  }

  @Test
  fun aBlockKeepsWhatWouldNeedQuotesOnOneLine() {
    assertEquals("k: |\n  a: b\n  # not a comment\n  - item\n  \"quoted\" 'too'\n  {x}\n", shown("a: b\n# not a comment\n- item\n\"quoted\" 'too'\n{x}\n"))
    assertEquals("k: |\n  tab\there\n  \tat the start\n", shown("tab\there\n\tat the start\n"))
    assertEquals("k: |\n  é ü\n  日本 🎉\n", shown("é ü\n日本 🎉\n"))
  }

  @Test
  fun emptyLinesOfABlockCarryNoIndent() {
    assertEquals("k: |\n  a\n\n\n  b\n", shown("a\n\n\nb\n"))
    assertEquals("k: |\n  a\n    deeper\n  b\n", shown("a\n  deeper\nb\n"))
  }

  @Test
  fun whatABlockWouldLoseStaysOnOneQuotedLine() {
    // A first line that starts with a space, after empty lines too: its indent would be read as the block's.
    assertEquals("k: \" lead\\nx\\n\"\n", shown(" lead\nx\n"))
    assertEquals("k: \"\\n  lead\\nx\\n\"\n", shown("\n  lead\nx\n"))
    // Spaces a person cannot see at the end of a line.
    assertEquals("k: \"trail \\nx\\n\"\n", shown("trail \nx\n"))
    assertEquals("k: \"a\\n  \\nb\\n\"\n", shown("a\n  \nb\n"))
    assertEquals("k: \"a\\t\\nb\\n\"\n", shown("a\t\nb\n"))
    // Line ends of another system, and characters with no shape.
    assertEquals("k: \"first\\r\\nsecond\\r\\n\"\n", shown("first\r\nsecond\r\n"))
    assertEquals("k: \"a\\u001bb\\nc\\n\"\n", shown("a\u001bb\nc\n"))
    assertEquals("k: \"a\\u0085b\\nc\\n\"\n", shown("a\u0085b\nc\n"))
    assertEquals("k: \"a\\u2028b\\nc\\n\"\n", shown("a\u2028b\nc\n"))
    // Only line breaks.
    assertEquals("k: \"\\n\"\n", shown("\n"))
    assertEquals("k: \"\\n\\n\"\n", shown("\n\n"))
  }

  @Test
  fun aStringOfOneLineIsQuotedOnlyWhenItHasToBe() {
    val plain = listOf("hello", "a b", "busybox:stable", "https://x.y/z?a=b", "100m", "1Gi", "10.0.0.1", "7.6.0", "v1.2", "08b60fe8-e9b1-45bb-99d3-22a61d954422", "2026-12-07-backup", "1e", "0x", "a#b", "a:b", "-c", "--flag=1", "é ü 日本", "/path/x", ".hidden", "a,b", "x*y", "back\\slash")
    for (s in plain) assertEquals(s, "k: $s\n", shown(s))
    val quoted =
      mapOf(
        "" to "\"\"",
        " lead" to "\" lead\"",
        "trail " to "\"trail \"",
        "a: b" to "\"a: b\"",
        "key:" to "\"key:\"",
        "a #b" to "\"a #b\"",
        "#x" to "\"#x\"",
        "tab\there" to "\"tab\\there\"",
        "true" to "\"true\"",
        "no" to "\"no\"",
        "null" to "\"null\"",
        "~" to "\"~\"",
        "12" to "\"12\"",
        "1e3" to "\"1e3\"",
        "0x1F" to "\"0x1F\"",
        "012" to "\"012\"",
        "0o17" to "\"0o17\"",
        "0b101" to "\"0b101\"",
        "+12" to "\"+12\"",
        "-0" to "\"-0\"",
        ".5" to "\".5\"",
        "5." to "\"5.\"",
        "1.5e3" to "\"1.5e3\"",
        "1_000" to "\"1_000\"",
        "5e_7" to "\"5e_7\"",
        "1,000" to "\"1,000\"",
        "1:30" to "\"1:30\"",
        "4180:4180" to "\"4180:4180\"",
        ".inf" to "\".inf\"",
        "-.INF" to "\"-.INF\"",
        ".NaN" to "\".NaN\"",
        "2026-12-07" to "\"2026-12-07\"",
        "2026-12-07T06:07:46Z" to "\"2026-12-07T06:07:46Z\"",
        "2026-12-07 06:07:46" to "\"2026-12-07 06:07:46\"",
        "- item" to "\"- item\"",
        "? q" to "\"? q\"",
        "---" to "\"---\"",
        "{json}" to "\"{json}\"",
        "[list]" to "\"[list]\"",
        "*star" to "\"*star\"",
        "&and" to "\"&and\"",
        "!bang" to "\"!bang\"",
        "|pipe" to "\"|pipe\"",
        ">fold" to "\">fold\"",
        "%pct" to "\"%pct\"",
        "@at" to "\"@at\"",
        "`tick" to "\"`tick\"",
        "'single'" to "\"'single'\"",
        "\"double\"" to "\"\\\"double\\\"\"",
        "\u00a0nbsp" to "\"\u00a0nbsp\"",
        "bom\ufeff" to "\"bom\\ufeff\"",
        "del\u007f" to "\"del\\u007f\"",
        "end\uffff" to "\"end\\uffff\"",
        "\tall:\n\techo\n" to "\"\\tall:\\n\\techo\\n\"",
      )
    for ((s, expected) in quoted) assertEquals(s, "k: $expected\n", shown(s))
  }

  @Test
  fun aKeyIsQuotedLikeAValue() {
    val yaml = YamlView.render(configMap("weird key: #" to "v", "123" to "digits", "true" to "word", "app.kubernetes.io/name" to "x", "" to "empty"))
    assertTrue(yaml, "  \"weird key: #\": v\n  \"123\": digits\n  \"true\": word\n  app.kubernetes.io/name: x\n  \"\": empty\n" in yaml)
  }

  private val tricky =
    listOf(
      "", " ", "true", "True", "no", "null", "~", "12", "1.5", "1e3", "0x1F", "012", "-c", "--flag=1", "- item", "a: b", "a #b", "#x", "key:", "busybox:stable", "10.0.0.1", "100m", "1Gi",
      "{json}", "[list]", "*star", "&and", "!bang", "%pct", "@at", "`tick", "'single'", "\"double\"", "back\\slash", "tab\there", "é ü 日本", "---", "? q", "a,b", ".hidden", "/path/x", "|pipe", ">fold", "7.6.0", "08b60fe8-e9b1-45bb-99d3-22a61d954422", "0o17", "0b101", "+12", "-0", ".5", "5.", "1.5e3", "1_000", "1,000", "1:30", "4180:4180", ".inf", "-.INF", ".NaN", "2026-12-07",
      "2026-12-07T06:07:46Z", "2026-12-07 06:07:46", "2026-12-07-backup", "1e", "0x", "v1.2",
      "one\ntwo", "one\ntwo\n", "one\ntwo\n\n", "one\n\ntwo\n", " lead\nx\n", "trail \nx\n", "\n", "\n\n", "\nx", "\n  x\n", "\n\n  x\ny\n", "x\r\ny", "x\ry\n", "  \n", "# not a comment\nkey: value\n",
      "tab\there\nx\n", "\tlead tab\nx\n", "x\n\ty\n", "a\t\nb\n", "a\n \nb\n", "a\n  deeper\n    more\nb", "- a\n- b\n", "---\nkind: X\n", "...\nx\n", "%YAML 1.2\nx\n", "a\u0085b", "a\u0085b\nc\n",
      "a\u2028b", "a\u2028b\nc\n", "a\u2029b\nc\n", "\ufeffbom", "\ufeffbom\nx\n", "bom\ufeff", "esc\u001b[0m", "esc\u001b[0m\nx\n", "del\u007f", "\u00a0nbsp", "nbsp\u00a0", "a\u00a0b\nc\u00a0\n", "emoji 🎉", "🎉\n🎉\n",
      "{\"apiVersion\":\"v1\",\"data\":{\"k\":\"a\\nb\\n\"}}\n", "spaces only at the very end  \n", "x\n\n\n\n", "<hidden>", "a\n#\n", "'\n\"\n",
    )

  private fun trickyObject() =
    buildJsonObject {
      put("apiVersion", "v1")
      put("kind", "ConfigMap")
      put("metadata", buildJsonObject { put("name", "site"); put("namespace", "web"); put("uid", "u-1"); put("resourceVersion", "41"); put("creationTimestamp", "2026-01-01T00:00:00Z") })
      put("data", buildJsonObject { tricky.forEachIndexed { i, s -> put("k$i", s) }; tricky.forEachIndexed { i, s -> put("$s|$i", "key") } })
      put("list", obj("""{"l":[[1,2],[],{},{"a":{"b":[{"c":1,"d":["x"]}]}},null,"s","a\nb\n",["x\ny"],{"k":"x\ny\n\n"}]}""")["l"]!!)
      put("status", buildJsonObject { put("note", "a\nb\n") })
    }

  @Test
  fun whatIsShownReadsBackAsTheSameValues() {
    val obj = trickyObject()
    val text = YamlView.render(obj)
    // Read as the editor reads a text: the view's YAML pasted into it changes no value.
    assertEquals(text, YamlEdit.clean(obj), read(text, YamlEdit.clean(obj)))
  }

  @Test
  fun aBlockAtTheEndOfTheTextKeepsItsEmptyLines() {
    val obj = configMap("k" to "x\n\n\n")
    val text = YamlView.render(obj)
    assertTrue(text, text.endsWith("  k: |+\n    x\n\n\n"))
    assertEquals(obj, read(text, obj))
  }

  @Test
  fun theViewAndTheEditorWriteTheSameYaml() {
    val obj = trickyObject()
    // The editor leaves out what the API server owns; what both show, they write alike.
    assertEquals(YamlEdit.text(obj), YamlView.render(YamlEdit.clean(obj)))
  }

  @Test
  fun managedFieldsOfTheObjectAreLeftOutAndADataKeyOfThatNameIsNot() {
    val yaml = YamlView.render(obj("""{"kind":"ConfigMap","metadata":{"name":"p","managedFields":[{"manager":"kubectl"}]},"data":{"managedFields":"mine"}}"""))
    assertEquals("kind: ConfigMap\nmetadata:\n  name: p\ndata:\n  managedFields: mine\n", yaml)
  }

  @Test
  fun aSecretStaysMaskedWhateverItsValues() {
    val yaml =
      YamlView.render(
        obj(
          """{"kind":"Secret","metadata":{"name":"s","annotations":{"kubectl.kubernetes.io/last-applied-configuration":"{\"data\":{\"cert\":\"c2VjcmV0\"}}\n","note":"kept"}},""" +
            """"data":{"cert":"LS0tCnNlY3JldAo="},"stringData":{"pem":"-----BEGIN-----\nsecret\n-----END-----\n"}}"""
        )
      )
    assertEquals(
      """
      kind: Secret
      metadata:
        name: s
        annotations:
          kubectl.kubernetes.io/last-applied-configuration: "<hidden>"
          note: kept
      data:
        cert: "<hidden>"
      stringData:
        pem: "<hidden>"

      """.trimIndent(),
      yaml,
    )
    assertFalse("secret" in yaml)
    assertFalse("c2VjcmV0" in yaml)
  }

  @Test
  fun plainWritesEveryKeyOfATreeThatIsNoObject() {
    assertEquals("managedFields:\n- a\nscript: |\n  set -e\n  run\n", YamlView.plain(obj("""{"managedFields":["a"],"script":"set -e\nrun\n"}""")))
  }
}
