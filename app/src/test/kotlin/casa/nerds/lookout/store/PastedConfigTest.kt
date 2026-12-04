package casa.nerds.lookout.store

import org.junit.Assert.assertEquals
import org.junit.Test

class PastedConfigTest {

  @Test
  fun tellsKubeconfigFromTalosconfig() {
    assertEquals(PastedConfig.KUBECONFIG, PastedConfig.of("apiVersion: v1\nkind: Config\nclusters:\n- name: lab\ncontexts:\n- name: admin@lab\n"))
    assertEquals(PastedConfig.TALOSCONFIG, PastedConfig.of("context: lab\ncontexts:\n  lab:\n    endpoints:\n      - 10.0.0.2\n    ca: x\n"))
    assertEquals(PastedConfig.UNKNOWN, PastedConfig.of("hello world"))
  }
}
