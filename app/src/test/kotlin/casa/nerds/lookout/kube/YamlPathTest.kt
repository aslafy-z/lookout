package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class YamlPathTest {

  /** The keys at the line of [text] that holds [marker], read with the marker taken out. */
  private fun at(text: String, marker: String = "^"): List<String> {
    val offset = text.indexOf(marker)
    return YamlPath.at(text.replace(marker, ""), offset)
  }

  private val deployment =
    """
    apiVersion: apps/v1
    kind: Deployment
    metadata:
      name: web
      labels:
        app.kubernetes.io/name: web
    spec:
      replicas: 2
      template:
        spec:
          containers:
          - name: app
            image: nginx
            ports:
            - containerPort: 80
          - name: side
            args:
            - --verbose
          volumes:
            - name: data
              emptyDir: {}
    """
      .trimIndent()

  private fun on(line: String, text: String = deployment): List<String> {
    val start = text.indexOf(line)
    check(start >= 0) { line }
    return YamlPath.at(text, start + line.length / 2)
  }

  @Test
  fun aKeyLineEndsOnItsOwnKey() {
    assertEquals(listOf("kind"), on("kind: Deployment"))
    assertEquals(listOf("spec", "replicas"), on("replicas: 2"))
    assertEquals(listOf("metadata", "labels", "app.kubernetes.io/name"), on("app.kubernetes.io/name: web"))
  }

  @Test
  fun listItemsAreSteppedThroughWhateverTheirIndent() {
    assertEquals(listOf("spec", "template", "spec", "containers", "name"), on("- name: app"))
    assertEquals(listOf("spec", "template", "spec", "containers", "image"), on("image: nginx"))
    assertEquals(listOf("spec", "template", "spec", "containers", "ports", "containerPort"), on("- containerPort: 80"))
    assertEquals(listOf("spec", "template", "spec", "containers", "name"), on("- name: side"))
    assertEquals(listOf("spec", "template", "spec", "volumes", "name"), on("- name: data"))
    assertEquals(listOf("spec", "template", "spec", "volumes", "emptyDir"), on("emptyDir: {}"))
  }

  @Test
  fun aLineWithNoKeyIsUnderTheKeysAboveIt() {
    assertEquals(listOf("spec", "template", "spec", "containers", "args"), on("- --verbose"))
    assertEquals(emptyList<String>(), at("^\nkind: X"))
    assertEquals(listOf("spec"), at("spec:\n  ^\n  x: 1"))
  }

  @Test
  fun theLinesOfABlockScalarAreItsKeys() {
    val text = "data:\n  script: |\n    run: this\n    ^and that\n  other: 1\n"
    assertEquals(listOf("data", "script"), at(text))
    assertEquals(listOf("data", "other"), at("data:\n  script: |\n    run: this\n  ^other: 1\n"))
    assertEquals(listOf("args"), at("args:\n- |\n  key: not a key^\n"))
    // A block as the first key of a list item holds the lines past that key, not past the dash.
    assertEquals(listOf("rules", "alert"), at("rules:\n- expr: |\n    up == 0\n  ^alert: Down\n"))
    assertEquals(listOf("rules", "expr"), at("rules:\n- expr: |\n    up ^== 0\n  alert: Down\n"))
  }

  @Test
  fun quotedKeysCommentsAndMarkersAreRead() {
    assertEquals(listOf("metadata", "annotations", "a: b"), at("metadata:\n  annotations:\n    \"a: b\": ^x\n"))
    assertEquals(listOf("data", "it's"), at("data:\n  'it''s': ^1\n"))
    assertEquals(listOf("spec"), at("spec:\n  # a note^\n  x: 1"))
    assertEquals(emptyList<String>(), at("spec:\n  x: 1\n# at the root^\n"))
    assertEquals(listOf("kind"), at("---\nkind: ^X\n"))
    assertEquals(emptyList<String>(), at("a:\n  b: 1\n---^\n"))
    assertEquals(listOf("spec", "url"), at("spec:\n  url: http://x:80/^\n"))
    assertEquals(listOf("spec", "x"), at("spec:\r\n  \r\n  x:\t^1\r\n"))
    // A marker stands alone on its line or before a space: `---x: 1` is a key.
    assertEquals(listOf("spec", "y"), at("---x: 1\nspec:\n  y: ^2\n"))
    assertEquals(listOf("kind"), at("--- # first\nkind: ^X\n"))
    // A tab after the dash of a list item.
    assertEquals(listOf("items", "b"), at("items:\n-\tb: ^1\n"))
  }

  @Test
  fun aLineBeingTypedIsReadAsFarAsItGoes() {
    assertEquals(listOf("spec", "rep"), at("spec:\n  rep:^"))
    assertEquals(listOf("spec"), at("spec:\n  rep^"))
    assertEquals(listOf("spec", "containers"), at("spec:\n  containers:\n  - ^"))
    // A blank line being typed on is under the keys left of the cursor.
    assertEquals(listOf("spec"), at("spec:\n  x: 1\n  ^"))
  }

  @Test
  fun theRootGivesTheKindOfTheText() {
    val text = "apiVersion: apps/v1 # pinned\r\nkind: \"Deployment\"\nmetadata:\n  kind: other\n"
    assertEquals("apps/v1", YamlPath.root(text, "apiVersion"))
    assertEquals("Deployment", YamlPath.root(text, "kind"))
    assertEquals(null, YamlPath.root("metadata:\n  kind: Pod\n", "kind"))
    assertEquals(null, YamlPath.root("kind:\n", "kind"))
  }
}
