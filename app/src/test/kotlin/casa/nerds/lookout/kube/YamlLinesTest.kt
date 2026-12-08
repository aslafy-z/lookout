package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlLinesTest {

  private val applied = "{\"apiVersion\":\"v1\",\"data\":{\"oauth2_proxy.cfg\":\"" + "email_domains = [ \\\"*\\\" ]\\n".repeat(8) + "\"},\"kind\":\"ConfigMap\"}"

  private val configMap =
    """
    apiVersion: v1
    kind: ConfigMap
    metadata:
      name: oauth2-proxy
      namespace: auth
      uid: 0b9c2f6e-1d2c-4c58-9a57-3c1f6f2f7a10
      resourceVersion: "184467"
      generation: 2
      creationTimestamp: "2026-11-02T09:14:07Z"
      labels:
        app.kubernetes.io/managed-by: Helm
        uid: not-the-objects
      annotations:
        kubectl.kubernetes.io/last-applied-configuration: |
          $applied
        meta.helm.sh/release-name: oauth2-proxy
    data:
      uid: a-key-of-the-data
      oauth2_proxy.cfg: |
        email_domains = [ "*" ]

        metadata:
          uid: text
    """.trimIndent() + "\n"

  private val lines = YamlLines.of(configMap)

  private fun YamlLines.said(line: YamlLine) = text.substring(line.start, line.end)

  private fun YamlLines.line(starting: String) = lines.first { said(it).trimStart().startsWith(starting) }

  @Test
  fun everyLineHasItsNumberAndItsPlaceInTheText() {
    assertEquals(configMap.removeSuffix("\n").split('\n'), lines.lines.map { lines.said(it) })
    assertEquals((1..lines.lines.size).toList(), lines.lines.map { it.number })
    assertEquals(listOf(YamlLine(1, 0, 3, 0, 2)), YamlLines.of("a:1").lines)
    assertEquals(listOf(YamlLine(1, 0, 3, 0, 2), YamlLine(2, 4, 4, 0, 0), YamlLine(3, 5, 6, 0, 2)), YamlLines.of("a:1\n\nb\n").lines)
    assertEquals(listOf(YamlLine(1, 0, 0, 0, 0)), YamlLines.of("").lines)
  }

  @Test
  fun aLineIsFoundFromAPlaceInTheText() {
    assertEquals(0, lines.at(0))
    assertEquals(1, lines.at(configMap.indexOf("kind")))
    assertEquals(1, lines.at(configMap.indexOf("kind") + "kind: ConfigMap".length))
    assertEquals(2, lines.at(configMap.indexOf("metadata")))
    assertEquals(lines.lines.lastIndex, lines.at(configMap.length))
    assertEquals(lines.lines.lastIndex, lines.at(configMap.length + 40))
  }

  @Test
  fun aWrappedLineHangsOneLevelUnderWhereItsTextStarts() {
    fun hang(line: String) = YamlLines.of(line).lines[0].hang
    assertEquals(2, hang("kind: ConfigMap"))
    assertEquals(6, hang("    image: registry.example.com/a/b"))
    assertEquals(6, hang("  - image: registry.example.com/a/b"))
    assertEquals(8, hang("  - - nested"))
    assertEquals(4, hang("- --flag=1"))
    assertEquals(2, hang("-x"))
    assertEquals(0, hang(""))
    assertEquals(0, hang("   "))
    // A line nested deeper than a phone is wide keeps room for its text.
    assertEquals(YamlLines.MAX_HANG, hang(" ".repeat(60) + "key: value"))
  }

  @Test
  fun theIndentAndListDashesLeadALine() {
    fun lead(line: String) = YamlLines.of(line).lines[0].lead
    assertEquals(0, lead("kind: ConfigMap"))
    assertEquals(4, lead("    image: registry.example.com/a/b"))
    assertEquals(4, lead("  - image: registry.example.com/a/b"))
    assertEquals(6, lead("  - - nested"))
    assertEquals(2, lead("- --flag=1"))
    assertEquals(0, lead("-x"))
    assertEquals(0, lead(""))
    assertEquals(0, lead("   "))
    // Past the hang a phone keeps room for, the whole indent still leads.
    assertEquals(60, lead(" ".repeat(60) + "key: value"))
    assertEquals(6, lines.line(applied).lead)
  }

  @Test
  fun whatTheServerSetOnTheObjectIsQuiet() {
    assertEquals(
      listOf("uid: 0b9c2f6e-1d2c-4c58-9a57-3c1f6f2f7a10", "resourceVersion: \"184467\"", "generation: 2", "creationTimestamp: \"2026-11-02T09:14:07Z\""),
      lines.lines.filter { it.quiet && lines.fold(it.number - 1) == null }.map { lines.said(it).trim() },
    )
    // The same words elsewhere are someone's data.
    assertTrue(lines.lines.filter { lines.said(it).trim().startsWith("uid: ") }.drop(1).none { it.quiet })
    val custom =
      YamlLines.of(
        "metadata:\n  annotations: {}\n  creationTimestamp: \"2026-11-02T09:14:07Z\"\n  deletionTimestamp: \"2026-11-03T09:14:07Z\"\n  finalizers:\n  - x\n  generation: 1\n  name: a\n  resourceVersion: \"7\"\n  selfLink: /x\n  uid: u\nspec:\n  uid: mine\n"
      )
    assertEquals(listOf(3, 7, 9, 10, 11), custom.lines.filter { it.quiet }.map { it.number })
    // A Talos resource has its own metadata, indented its own way: nothing of it is quiet.
    assertTrue(YamlLines.of("metadata:\n    namespace: network\n    version: 2\n    uid: x\nspec:\n    uid: y\n").lines.none { it.quiet })
  }

  @Test
  fun theCopyOfTheObjectKubectlKeepsIsFolded() {
    val key = lines.line("kubectl.kubernetes.io/last-applied-configuration")
    val fold = lines.folds.single()
    assertEquals(YamlFold(key.number - 1, key.number, key.start + "    kubectl.kubernetes.io/last-applied-configuration:".length), fold)
    assertEquals(fold, lines.fold(fold.first))
    assertEquals(fold, lines.fold(fold.last))
    assertNull(lines.fold(fold.first - 1))
    assertNull(lines.fold(fold.last + 1))
    assertTrue(lines.lines[fold.first].quiet && lines.lines[fold.last].quiet)
    // Folded, its key line stays and what it holds goes; open, every line shows.
    assertEquals(lines.lines.indices.toList() - fold.last, lines.shown(emptySet()))
    assertEquals(lines.lines.indices.toList(), lines.shown(setOf(fold.first)))
  }

  @Test
  fun aFoldEndsWhereTheNextKeyStarts() {
    val long = "x".repeat(300)
    val keep = YamlLines.of("metadata:\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: |+\n      $long\n\n\n    z: 1\n  name: a\n")
    assertEquals(YamlFold(2, 5, keep.lines[2].end - 3), keep.folds.single())
    val last = YamlLines.of("metadata:\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: |\n      $long\nspec: {}\n")
    assertEquals(2..3, last.folds.single().let { it.first..it.last })
    val quoted = YamlLines.of("metadata:\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: \"$long\"\n    z: 1\n")
    assertEquals(YamlFold(2, 2, quoted.lines[2].start + "    kubectl.kubernetes.io/last-applied-configuration:".length), quoted.folds.single())
    assertEquals(listOf(0, 1, 2, 3), quoted.shown(emptySet()))
  }

  @Test
  fun aShortOrHiddenCopyAndTheSameKeyElsewhereAreNotFolded() {
    assertTrue(YamlLines.of("metadata:\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: \"<hidden>\"\n").folds.isEmpty())
    val long = "x".repeat(300)
    assertTrue(YamlLines.of("metadata:\n  labels:\n    kubectl.kubernetes.io/last-applied-configuration: \"$long\"\n").folds.isEmpty())
    assertTrue(YamlLines.of("spec:\n  template:\n    metadata:\n      annotations:\n        kubectl.kubernetes.io/last-applied-configuration: \"$long\"\n").folds.isEmpty())
    assertTrue(YamlLines.of("data:\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: \"$long\"\n").folds.isEmpty())
  }
}
