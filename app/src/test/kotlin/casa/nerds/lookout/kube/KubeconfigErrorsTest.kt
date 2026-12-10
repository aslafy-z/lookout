package casa.nerds.lookout.kube

import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.talos.Talosconfig
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Broken kubeconfigs (`src/test/resources/kubeconfig/errors/`) and what Lookout says of each:
 * the line, the field, then the fix. A context that cannot be used never keeps the others out.
 */
class KubeconfigErrorsTest {
  private fun fixture(name: String) = javaClass.getResource("/kubeconfig/errors/$name.yaml")!!.readText()

  private fun failure(block: () -> Unit): ConfigException = (runCatching(block).exceptionOrNull() ?: error("no failure")) as ConfigException

  private val flatten = "Embed it with kubectl config view --minify --flatten, or scan the codes of lookout-qr.sh, which does the same."
  private val export = "Export the file again with kubectl config view --minify --flatten."
  private val keep = "Export it with kubectl config view --minify --flatten, which keeps it."
  private val credentials = "Embed a token or a client certificate."

  /** Fixture, context, then the problem and the fix the context gets. */
  private val contexts =
    listOf(
      Triple("dangling", "gone-cluster", "Line 22: Context \"gone-cluster\" names cluster \"prod\", which the file does not have" to export),
      Triple("dangling", "gone-user", "Line 27: Context \"gone-user\" names user \"robot\", which the file does not have" to export),
      Triple("dangling", "half", "Line 33: Context \"half\" names no cluster" to export),
      Triple("dangling", "no-server", "Line 9: Cluster \"empty\" has no server" to "Add the address of its API server as server, such as https://10.0.0.1:6443."),
      Triple("base64", "bad-key", "Line 15: client-key-data of \"bad-key\" is not valid base64" to "Copy it again from the original file."),
      Triple("base64", "bad-ca", "Line 10: certificate-authority-data of \"bad-ca\" is not valid base64" to "Copy it again from the original file."),
      Triple("base64", "pem-text", "Line 18: client-certificate-data of \"pem-text\" is PEM text where base64 belongs" to "Encode it with base64 -w0, or copy it again from the original file."),
      Triple("base64", "twice", "Line 22: client-certificate-data of \"twice\" is base64, but not of a PEM certificate" to "It may be encoded twice; copy it again from the original file."),
      Triple("base64", "omitted", "Line 26: client-certificate-data of \"omitted\" was left out by kubectl config view (DATA+OMITTED)" to keep),
      Triple("base64", "redacted", "Line 30: token of \"redacted\" was left out by kubectl config view (REDACTED)" to keep),
      Triple("base64", "half", "Line 33: User \"half\" has client-certificate-data without client-key-data" to export),
      Triple("files", "ca-file", "Line 7: Cluster \"minikube\" reads certificate-authority from a file on the computer: /home/me/.minikube/ca.crt" to flatten),
      Triple("files", "cert-file", "Line 14: User \"minikube\" reads client-certificate from a file on the computer: /home/me/.minikube/profiles/minikube/client.crt" to flatten),
      Triple("files", "key-file", "Line 19: User \"half-file\" reads client-key from a file on the computer: /home/me/client.key" to flatten),
      Triple("files", "token-file", "Line 22: User \"filed-token\" reads its token from a file on the computer: /var/run/secrets/kubernetes.io/serviceaccount/token" to "Put the token itself under token; flattening does not copy it."),
      Triple("files", "basic", "Line 25: User \"basic\" signs in with a username and a password, which Kubernetes no longer accepts" to credentials),
      Triple("files", "nothing", "Line 28: User \"nothing\" has no credentials Lookout can use" to credentials),
      Triple("auth", "teleport", "Line 12: User \"teleport\" signs in with the exec plugin \"/usr/local/bin/tsh\", which this device cannot run" to "A token or a client certificate embedded in the kubeconfig works."),
      Triple("auth", "legacy-oidc", "Line 22: User \"legacy-oidc\" uses the legacy oidc auth-provider, which Lookout does not run" to "Switch it to the kubelogin exec plugin (kubectl oidc-login): Lookout signs in at the issuer itself."),
      Triple("auth", "legacy-azure", "Line 29: User \"legacy-azure\" uses the legacy azure auth-provider, which Lookout does not run" to "Convert it with kubelogin convert-kubeconfig: Lookout signs in at Microsoft Entra ID itself."),
      Triple("auth", "openstack", "Line 40: User \"openstack\" uses the auth-provider \"openstack\", which Lookout does not run" to credentials),
    )

  @Test
  fun eachBrokenContextSaysItsLineItsFieldAndTheFix() {
    for ((file, context, expected) in contexts) {
      val error = failure { Kubeconfig.parse(fixture(file)).resolve(context) }
      assertEquals("$file/$context", expected.first, error.what.en())
      assertEquals("$file/$context", expected.second, error.fix?.en())
      assertEquals("$file/$context", "${expected.first}. ${expected.second}", error.en())
    }
  }

  @Test
  fun theImportSheetListsEachContextWithItsOwnState() {
    for ((file, context, expected) in contexts) {
      val line = (ConfigPreview.of(fixture(file)) as ConfigPreview.Kube).contexts.single { it.name == context }
      assertEquals("$file/$context", expected.first, line.problem?.en())
      assertEquals("$file/$context", expected.second, line.fix?.en())
    }
  }

  @Test
  fun anUnknownExecPluginNamesItsProgram() {
    val error = failure { Kubeconfig.parse(fixture("auth")).resolve("teleport") }
    assertEquals("tsh", (error as ExecPluginException).program)
  }

  @Test
  fun cloudSignInAndKnownAuthProvidersStillResolve() {
    val config = Kubeconfig.parse(fixture("auth"))
    assertTrue(config.resolve("eks").auth is Auth.Cloud)
    assertTrue(config.resolve("gcp").auth is Auth.Cloud)
  }

  @Test
  fun twoGoodContextsImportNextToABadOne() {
    val preview = ConfigPreview.of(fixture("mixed")) as ConfigPreview.Kube
    assertEquals(listOf("home", "work", "broken"), preview.contexts.map { it.name })
    assertEquals(listOf("https://192.168.1.10:6443", "https://k8s.example.com", null), preview.contexts.map { it.where })
    assertEquals(listOf(null, null), preview.contexts.take(2).map { it.problem })
    assertEquals("Line 23: client-key-data of \"broken\" was left out by kubectl config view (DATA+OMITTED)", preview.contexts[2].problem?.en())
    assertEquals(keep, preview.contexts[2].fix?.en())
    assertNull(preview.note)
  }

  @Test
  fun aCurrentContextThatNamesNothingIsANoteNotARefusal() {
    val preview = ConfigPreview.of(fixture("dangling")) as ConfigPreview.Kube
    assertEquals("Line 3: current-context names \"staging\", which is not a context of this file; Lookout ignores it", preview.note?.en())
    assertNull(preview.contexts.single { it.name == "lab" }.problem)
  }

  @Test
  fun aYamlSyntaxErrorNamesItsLineAndColumn() {
    val error = failure { Kubeconfig.parse(fixture("yaml-syntax")) }
    assertEquals("Line 7, column 4 is not valid YAML", error.what.en())
    assertEquals("Check the indentation and the quotes on that line and the one before it.", error.fix?.en())
    assertEquals("expected <block end>, but found '<block mapping start>' (is the indentation level of this line or a line nearby incorrect?)", error.detail)
    val refused = ConfigPreview.of(fixture("yaml-syntax")) as ConfigPreview.Refused
    assertEquals("Line 7, column 4 is not valid YAML", refused.why.en())
    assertEquals(error.detail, refused.detail)
  }

  @Test
  fun aTabInTheIndentationNamesItsLine() {
    assertEquals("Line 6, column 1 is not valid YAML", failure { Kubeconfig.parse(fixture("yaml-tab")) }.what.en())
  }

  @Test
  fun anEntryWithoutANameNamesItsLine() {
    assertEquals("Line 14: this entry has no name", failure { Kubeconfig.parse(fixture("no-name")) }.what.en())
  }

  @Test
  fun anEmptyFileSaysSo() {
    assertEquals("The file is empty", failure { Kubeconfig.parse("") }.what.en())
  }

  @Test
  fun aTalosconfigSaysTheLineAndTheFieldToo() {
    val config = Talosconfig.parse(javaClass.getResource("/talosconfig/broken.yaml")!!.readText())
    config.resolve("lab")
    assertEquals("Line 12: key of \"copied\" is not valid base64", failure { config.resolve("copied") }.what.en())
    assertEquals("Line 16: crt of \"plain\" is PEM text where base64 belongs", failure { config.resolve("plain") }.what.en())
    assertEquals("Line 3, column 1 is not valid YAML", failure { Talosconfig.parse("context: a\ncontexts: [\n") }.what.en())
  }
}
