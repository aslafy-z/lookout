package casa.nerds.lookout.kube

import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.talos.Talosconfig
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the parser throws beside its own syntax errors turns into the import's parse error, never a crash. */
class ConfigYamlTest {
  private fun failure(block: () -> Unit): ConfigException {
    val thrown = runCatching(block).exceptionOrNull() ?: error("no failure")
    assertTrue("${thrown.javaClass.name}: ${thrown.message}", thrown is ConfigException)
    return thrown as ConfigException
  }

  private fun kubeconfig(server: String) =
    """
    apiVersion: v1
    kind: Config
    current-context: lab
    clusters:
    - name: lab
      cluster:
        server: $server
    users:
    - name: me
      user:
        token: abc
    contexts:
    - name: lab
      context:
        cluster: lab
        user: me
    """
      .trimIndent()

  @Test
  fun aRawControlCharacterNamesItsLineAndCodePoint() {
    val error = failure { Kubeconfig.parse(kubeconfig("https://k8s.example.com\u0007")) }
    assertEquals("Line 7: YAML does not allow the character U+0007", error.what.en())
    assertEquals("Delete it, or copy the file again from the original.", error.fix?.en())
  }

  @Test
  fun aControlCharacterInAQuotedValueIsRefusedToo() {
    assertEquals("Line 7: YAML does not allow the character U+001B", failure { Kubeconfig.parse(kubeconfig("\"https://k8s.example.com\u001b\"")) }.what.en())
  }

  @Test
  fun theImportSheetRefusesTheFileWithTheSameWords() {
    val refused = ConfigPreview.of(kubeconfig("https://k8s.example.com\u0000")) as ConfigPreview.Refused
    assertEquals("Line 7: YAML does not allow the character U+0000", refused.why.en())
  }

  @Test
  fun aTalosconfigWithAControlCharacterNamesItsLine() {
    assertEquals("Line 2: YAML does not allow the character U+0001", failure { Talosconfig.parse("context: lab\ncontexts:\u0001\n") }.what.en())
  }

  @Test
  fun listsNestedTooDeepAreAParseErrorNotACrash() {
    val deep = "apiVersion: v1\nkind: Config\nclusters: " + "[".repeat(20_000) + "]".repeat(20_000) + "\n"
    assertEquals("The file cannot be read", failure { Kubeconfig.parse(deep) }.what.en())
  }

  @Test
  fun aDirectiveTheParserRefusesIsAParseErrorNotACrash() {
    val error = failure { Kubeconfig.parse("%YAML 2.0\n---\n" + kubeconfig("https://k8s.example.com")) }
    assertEquals("The file cannot be read", error.what.en())
  }
}
