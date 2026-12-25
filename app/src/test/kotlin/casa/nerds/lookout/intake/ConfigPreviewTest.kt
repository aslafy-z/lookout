package casa.nerds.lookout.intake

import casa.nerds.lookout.kube.KubeWay
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.en
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigPreviewTest {
  private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

  private val pem = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"
  private val keyPem = "-----BEGIN ED25519 PRIVATE KEY-----\nBBBB\n-----END ED25519 PRIVATE KEY-----\n"

  private val kubeconfig =
    """
    apiVersion: v1
    kind: Config
    current-context: admin@lab
    clusters:
    - name: lab
      cluster:
        server: https://10.0.0.1:6443
        certificate-authority-data: ${b64(pem)}
    users:
    - name: admin
      user:
        token: s3cr3t-token
    - name: cloud
      user:
        exec:
          command: aws
    contexts:
    - name: admin@lab
      context: {cluster: lab, user: admin}
    - name: cloud@lab
      context: {cluster: lab, user: cloud}
    """
      .trimIndent()

  private val talosconfig =
    """
    context: lab
    contexts:
      lab:
        endpoints: [10.0.0.2, 10.0.0.3]
        ca: ${b64(pem)}
        crt: ${b64(pem)}
        key: ${b64(keyPem)}
      half:
        endpoints: [10.0.0.9]
    """
      .trimIndent()

  @Test
  fun aKubeconfigShowsItsContextsAndWhereTheyLead() {
    val preview = ConfigPreview.of(kubeconfig) as ConfigPreview.Kube
    assertEquals(listOf("admin@lab", "cloud@lab"), preview.contexts.map { it.name })
    assertEquals("https://10.0.0.1:6443", preview.contexts[0].where)
    assertNull(preview.contexts[0].problem)
    assertEquals(kubeconfig, preview.text)
  }

  @Test
  fun aContextThatCannotWorkSaysWhy() {
    val cloud = (ConfigPreview.of(kubeconfig) as ConfigPreview.Kube).contexts[1]
    assertNull(cloud.where)
    assertTrue(cloud.problem!!.en(), "aws" in cloud.problem.en())
  }

  @Test
  fun aTalosconfigShowsItsContextsAndEndpoints() {
    val preview = ConfigPreview.of(talosconfig) as ConfigPreview.Talos
    assertEquals(listOf("lab", "half"), preview.contexts.map { it.name })
    assertEquals("10.0.0.2, 10.0.0.3", preview.contexts[0].where)
    assertNull(preview.contexts[0].problem)
    assertTrue(preview.contexts[1].problem != null)
  }

  @Test
  fun whatIsNoConfigIsRefused() {
    assertEquals("This is not a kubeconfig, a talosconfig or an AWS config.", (ConfigPreview.of("hello world") as ConfigPreview.Refused).why.en())
    assertEquals("This is not a kubeconfig, a talosconfig or an AWS config.", (ConfigPreview.of("") as ConfigPreview.Refused).why.en())
  }

  @Test
  fun aConfigTheStoreWouldRefuseIsRefused() {
    assertEquals("This kubeconfig has no context", (ConfigPreview.of("kind: Config\nclusters: []\n") as ConfigPreview.Refused).why.en())
    assertTrue((ConfigPreview.of("kind: Config\nclusters: [\n") as ConfigPreview.Refused).why.en().endsWith("is not valid YAML"))
    // The context a talosconfig names has to be usable: it is the one paired on import.
    val broken = "context: half\ncontexts:\n  half:\n    endpoints: [10.0.0.9]\n"
    assertTrue(ConfigPreview.of(broken) is ConfigPreview.Refused)
  }

  @Test
  fun anAwsConfigListsItsProfilesWithTheWayEachSignsIn() {
    val text = "[profile dev]\nsso_session = example\nsso_account_id = 123456789012\nsso_role_name = ReadOnly\n[sso-session example]\nsso_start_url = https://example.awsapps.com/start\nsso_region = eu-west-1\n[profile vault]\ncredential_process = vault\n[profile key]\naws_access_key_id = AKIDEXAMPLE\naws_secret_access_key = s3cr3t-key\nnot a setting\n"
    val preview = ConfigPreview.of(text) as ConfigPreview.Aws
    assertEquals(listOf("dev", "key", "vault"), preview.contexts.map { it.name })
    assertEquals("IAM Identity Center, role ReadOnly in account 123456789012", preview.contexts[0].about!!.en())
    assertEquals("https://example.awsapps.com/start", preview.contexts[0].where)
    assertEquals("Access key", preview.contexts[1].about!!.en())
    assertEquals("Profile vault gets its credentials from a program (credential_process), which this device cannot run.", preview.contexts[2].problem!!.en())
    assertEquals(1, preview.keys)
    assertEquals("Line 13 was skipped: it is not a section, a setting or a comment.", preview.note!!.en())
    assertFalse("s3cr3t" in preview.toString() + preview.contexts.toString())
    assertEquals("This AWS file has no profile.", (ConfigPreview.of("[sso-session example]\nsso_region = eu-west-1\n") as ConfigPreview.Refused).why.en())
  }

  @Test
  fun aPreviewNeverPrintsTheConfig() {
    val printed = ConfigPreview.of(kubeconfig).toString() + ConfigPreview.of(talosconfig).toString()
    assertFalse(printed, "s3cr3t" in printed || b64(pem) in printed)
  }

  @Test
  fun bytesFromAnotherAppBecomeTextOrARefusal() {
    assertEquals("kind: Config\n", Incoming.ofBytes("kind: Config\n".toByteArray()).text)
    // A byte order mark some editors write is not part of the file.
    assertEquals("kind: Config\n", Incoming.ofBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "kind: Config\n".toByteArray()).text)
    // `>` in Windows PowerShell 5 writes UTF-16.
    val mark = "\uFEFF"
    assertEquals("kind: Config # é\r\n", Incoming.ofBytes((mark + "kind: Config # é\r\n").toByteArray(Charsets.UTF_16LE)).text)
    assertEquals("kind: Config\n", Incoming.ofBytes((mark + "kind: Config\n").toByteArray(Charsets.UTF_16BE)).text)
    assertEquals("Lookout could not read what was shared.", Incoming.ofBytes(null).refusal!!.en())
    assertEquals("This is too large to be a kubeconfig or a talosconfig.", Incoming.ofBytes(ByteArray(Incoming.MAX_BYTES + 1)).refusal!!.en())
    assertNull(Incoming.ofBytes(ByteArray(Incoming.MAX_BYTES + 1)).text)
    assertFalse("Config" in Incoming.ofBytes("kind: Config\n".toByteArray()).toString())
  }

  private fun lab(cluster: String = "", user: String = "") =
    """
    clusters:
    - name: lab
      cluster:
        server: https://10.0.0.1:6443
$cluster
    users:
    - name: admin
      user:
        token: s3cr3t-token
$user
    contexts:
    - name: admin@lab
      context: {cluster: lab, user: admin}
    """
      .trimIndent()

  /** The clusters stored from [text], as the store lists them. */
  private fun stored(text: String): List<StoredCluster> {
    val config = Kubeconfig.parse(text)
    return config.contexts.map { StoredCluster("f1", it.name, config.resolve(it.name).server, null, way = KubeWay.of(config.resolve(it.name)), address = config.servers[it.name]) }
  }

  private fun preview(text: String) = ConfigPreview.of(text) as ConfigPreview.Kube

  private val open = lab("        insecure-skip-tls-verify: true\n        proxy-url: http://me:s3cr3t-word@192.0.2.9:3128", "        as: alice")

  @Test
  fun whatSeveralContextsLeaveOpenIsSaidOnce() {
    val both = KubeWay(unchecked = true, issuerUnchecked = true)
    assertEquals(listOf(KubeWay.Open.SERVER), KubeWay.shared(listOf(both, KubeWay(unchecked = true), KubeWay())))
    assertEquals("one alone says it in full", emptyList<KubeWay.Open>(), KubeWay.shared(listOf(both, KubeWay())))
  }

  @Test
  fun aContextSaysWhatItsAddressDoesNotTell() {
    val way = preview(open).contexts.single().way!!
    assertEquals(listOf(KubeWay.Open.SERVER), way.open)
    assertEquals(listOf("Goes through the proxy http://me:•••@192.0.2.9:3128", "Acts as alice"), way.told.map { it.en() })
    assertFalse("s3cr3t" in way.toString())
    val plain = preview(kubeconfig).contexts.first().way!!
    assertTrue(plain.open.isEmpty() && plain.told.isEmpty())
  }

  @Test
  fun aFileThatChangesHowAStoredContextIsReachedSaysWhat() {
    val changes = preview(open).changes(stored(lab()))
    assertEquals(mapOf("admin@lab" to listOf("the check of the server's certificate", "the proxy", "who it acts as")), changes.mapValues { (_, parts) -> parts.map { it.en() } })
    assertEquals(listOf("the CA"), preview(lab("        certificate-authority-data: ${b64(pem)}")).changes(stored(lab())).values.single().map { it.en() })
  }

  @Test
  fun newCredentialsAloneOrAnotherServerChangeNothingToTell() {
    assertTrue(preview(lab().replace("s3cr3t-token", "another")).changes(stored(lab())).isEmpty())
    assertTrue(preview(open).changes(stored(lab().replace("10.0.0.1", "10.0.0.2"))).isEmpty())
    assertTrue(preview(open).changes(emptyList()).isEmpty())
  }
}
