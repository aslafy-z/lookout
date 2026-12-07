package casa.nerds.lookout.intake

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
    assertTrue(cloud.problem!!.en(), "aws" in cloud.problem!!.en())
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
    assertEquals("This is not a kubeconfig or a talosconfig.", (ConfigPreview.of("hello world") as ConfigPreview.Refused).why.en())
    assertEquals("This is not a kubeconfig or a talosconfig.", (ConfigPreview.of("") as ConfigPreview.Refused).why.en())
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
  fun aPreviewNeverPrintsTheConfig() {
    val printed = ConfigPreview.of(kubeconfig).toString() + ConfigPreview.of(talosconfig).toString()
    assertFalse(printed, "s3cr3t" in printed || b64(pem) in printed)
  }

  @Test
  fun bytesFromAnotherAppBecomeTextOrARefusal() {
    assertEquals("kind: Config\n", Incoming.ofBytes("kind: Config\n".toByteArray()).text)
    // A byte order mark some editors write is not part of the file.
    assertEquals("kind: Config\n", Incoming.ofBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "kind: Config\n".toByteArray()).text)
    assertEquals("Lookout could not read what was shared.", Incoming.ofBytes(null).refusal!!.en())
    assertEquals("This is too large to be a kubeconfig or a talosconfig.", Incoming.ofBytes(ByteArray(Incoming.MAX_BYTES + 1)).refusal!!.en())
    assertNull(Incoming.ofBytes(ByteArray(Incoming.MAX_BYTES + 1)).text)
    assertFalse("Config" in Incoming.ofBytes("kind: Config\n".toByteArray()).toString())
  }
}
