package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

/** `openapi/apps-v1.json` is the cluster's `/openapi/v3/apis/apps/v1`, trimmed to a few fields of a Deployment. */
class YamlCompleteTest {

  private val apps = OpenApiIndex.of(javaClass.getResource("/openapi/apps-v1.json")!!.readText())!!
  private val deployment = KindSchemas.fromOpenApi(apps, "apps", "v1", "Deployment")!!

  /** The suggestions at [marker] in [text], read with the marker taken out. */
  private fun suggest(text: String, marker: String = "^"): List<YamlSuggestion> = YamlComplete.at(text.replace(marker, ""), text.indexOf(marker), deployment)

  private fun labels(text: String) = suggest(text).map { it.label }

  private val pod = "spec:\n  template:\n    spec:\n      containers:\n"

  @Test
  fun aNewLineGetsTheFieldsTheTextDoesNotSet() {
    assertEquals(listOf("spec", "metadata", "status"), labels("apiVersion: apps/v1\nkind: Deployment\n^"))
    // What the schema requires comes first.
    assertEquals(listOf("selector", "template", "strategy"), labels("spec:\n  replicas: 2\n  ^"))
    assertEquals(listOf("strategy"), labels("spec:\n  ^\n  selector: {}\n  template: {}\n  replicas: 1\n"))
  }

  @Test
  fun whatIsTypedNarrowsTheFields() {
    val found = suggest("spec:\n  te^")
    assertEquals(listOf("template"), found.map { it.label })
    assertEquals(8, found.single().start)
    assertEquals(10, found.single().end)
    assertEquals(listOf("image", "imagePullPolicy"), labels(pod + "      - name: a\n        im^"))
  }

  @Test
  fun anItemOfAListHasItsOwnFields() {
    assertEquals(listOf("name", "image", "imagePullPolicy", "ports", "resources"), labels(pod + "      - name: a\n        image: x\n      - ^"))
    assertEquals(listOf("imagePullPolicy", "ports", "resources"), labels(pod + "      - name: a\n        image: x\n        ^\n      - name: b\n"))
  }

  @Test
  fun aFieldComesWithWhatGoesUnderIt() {
    val inserts = suggest(pod + "      - name: a\n        ^").associate { it.label to it.insert }
    assertEquals("image: ", inserts["image"])
    assertEquals("ports:\n        - ", inserts["ports"])
    assertEquals("resources:\n          ", inserts["resources"])
  }

  @Test
  fun aValueGetsWhatTheSchemaAllows() {
    assertEquals(listOf("Always", "IfNotPresent", "Never"), labels(pod + "      - name: a\n        imagePullPolicy: ^"))
    assertEquals(listOf("IfNotPresent"), labels(pod + "      - name: a\n        imagePullPolicy: i^"))
    assertEquals(emptyList<String>(), labels(pod + "      - name: a\n        image: ngi^"))
  }

  @Test
  fun aKeyAlreadyWrittenGetsNoFieldsAndAValueIsReplacedWhole() {
    assertEquals(emptyList<String>(), labels("s^pec:\n  replicas: 1\n"))
    assertEquals(emptyList<String>(), labels(pod + "      - name: a\n        image^: x\n"))
    val policy = suggest(pod + "      - name: a\n        imagePullPolicy: Al^wys\n").single()
    assertEquals("Always", policy.insert)
    assertEquals(pod.length + 16 + 30, policy.end)
  }

  @Test
  fun aLineRightUnderAListStartsItsFirstItem() {
    val first = suggest(pod + "        ^").associate { it.label to it.insert }
    assertEquals("- name: ", first["name"])
    assertEquals("- ports:\n          - ", first["ports"])
  }

  @Test
  fun anotherDocumentOrAnOddLineEndDoesNotCount() {
    assertEquals(listOf("spec", "metadata", "status"), labels("apiVersion: apps/v1\nkind: Deployment\n---\napiVersion: apps/v1\nkind: Deployment\n^"))
    assertEquals(listOf("selector", "template", "strategy"), labels("spec:\n  replicas: 2\r3\n  ^"))
    assertEquals(listOf("imagePullPolicy", "ports", "resources"), labels(pod + "      -\n        name: a\n        image: x\n        ^"))
    // The item a dash alone opened has begun: no second dash.
    assertEquals("imagePullPolicy: ", suggest(pod + "      -\n        name: a\n        image: x\n        ^").first().insert)
    // Over the items of a list not indented under its key, a new item stands at their column.
    val first = suggest(pod + "        ^\n      - name: a\n").first { it.label == "name" }
    assertEquals("- name: ", first.insert)
    assertEquals(pod.length + 6, first.start)
  }

  @Test
  fun aCommentOrAnUnknownPlaceGetsNothing() {
    assertEquals(emptyList<String>(), labels("spec:\n  # te^"))
    assertEquals(emptyList<String>(), labels("spec:\n  nothing:\n    ^"))
    assertEquals(emptyList<String>(), labels("spec:\n  \"te^"))
  }
}
