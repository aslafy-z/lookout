package casa.nerds.lookout.store

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PastedConfigTest {

  @Test
  fun tellsKubeconfigFromTalosconfig() {
    assertEquals(PastedConfig.KUBECONFIG, PastedConfig.of("apiVersion: v1\nkind: Config\nclusters:\n- name: lab\ncontexts:\n- name: admin@lab\n"))
    assertEquals(PastedConfig.TALOSCONFIG, PastedConfig.of("context: lab\ncontexts:\n  lab:\n    endpoints:\n      - 10.0.0.2\n    ca: x\n"))
    assertEquals(PastedConfig.UNKNOWN, PastedConfig.of("hello world"))
  }

  @Test
  fun aKubeconfigInJsonIsOne() {
    assertEquals(PastedConfig.KUBECONFIG, PastedConfig.of("{\n    \"kind\": \"Config\",\n    \"clusters\": []\n}\n"))
    assertEquals(PastedConfig.UNKNOWN, PastedConfig.of("{\"kind\": \"Pod\"}"))
  }

  private val kubeconfig = "apiVersion: v1\nkind: Config\nclusters:\n- name: edge\n  cluster:\n    server: https://192.0.2.7:6443\ncontexts:\n- name: edge-admin@edge\n"
  private val talosconfig = "context: edge\ncontexts:\n  edge:\n    endpoints:\n      - 192.0.2.7\n"

  private fun base64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

  @Test
  fun aConfigInBase64IsThatConfig() {
    assertEquals(kubeconfig, PastedConfig.held(base64(kubeconfig)))
    assertEquals("on lines of 76", kubeconfig, PastedConfig.held(base64(kubeconfig).chunked(76).joinToString("\n", postfix = "\n")))
    assertEquals(talosconfig, PastedConfig.held(base64(talosconfig)))
    assertEquals("a plain one stays", kubeconfig, PastedConfig.held(kubeconfig))
  }

  @Test
  fun aSecretGivesTheConfigItKeeps() {
    val made = "apiVersion: v1\ndata:\n  cluster: ${base64("edge")}\n  value: ${base64(kubeconfig)}\nkind: Secret\nmetadata:\n  name: edge-kubeconfig\ntype: cluster.x-k8s.io/secret\n"
    assertEquals(kubeconfig, PastedConfig.held(made))
    assertEquals(kubeconfig, PastedConfig.held("{\"apiVersion\":\"v1\",\"data\":{\"config\":\"${base64(kubeconfig)}\"},\"kind\":\"Secret\"}"))
    assertEquals(kubeconfig, PastedConfig.held("kind: Secret\nstringData:\n  admin.conf: |\n${kubeconfig.trimEnd().prependIndent("    ")}\n"))
  }

  @Test
  fun aTextThatHoldsNoConfigStaysAsItIs() {
    for (text in listOf("hello world", "", "kind: Secret\ndata:\n  password: ${base64("hunter2")}\n", "kind: Secret\ndata: [", "kind: ConfigMap\ndata:\n  value: ${base64(kubeconfig)}\n")) assertEquals(text, PastedConfig.held(text))
  }

  @Test
  fun aValueIsAKubeconfigWhenItHasContexts() {
    assertTrue(PastedConfig.isKubeconfig(kubeconfig))
    assertTrue(PastedConfig.isKubeconfig("{\"clusters\": [], \"contexts\": []}"))
    assertFalse("another app's setting", PastedConfig.isKubeconfig("clusters:\n- name: kafka\n"))
    assertFalse(PastedConfig.isKubeconfig(talosconfig))
    assertFalse(PastedConfig.isKubeconfig("hunter2"))
  }
}
