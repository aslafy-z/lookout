package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TalosFileGateTest {

  private fun refused(path: String) = assertNotNull("$path should be refused", TalosFileGate.refusal(path)?.en())

  private fun read(path: String) = assertNull("$path should be read", TalosFileGate.refusal(path)?.en())

  @Test
  fun ordinaryPathsAreRead() {
    listOf("/", "/etc", "/etc/os-release", "/etc/hosts", "/etc/resolv.conf", "/etc/cri/containerd.toml", "/etc/kubernetes/kubelet.yaml", "/var/log", "/var/lib/kubelet/config.yaml", "/proc/meminfo", "/proc/1/status", "/sys/class/net", "/usr/bin", "/system/run", "/etc/ssl/certs/ca-certificates").forEach(::read)
  }

  @Test
  fun theSecretsTreesAreRefused() {
    listOf("/system/secrets", "/system/secrets/etcd/peer.crt", "/var/lib/kubelet/pki", "/var/lib/kubelet/pki/kubelet-client-current.pem", "/etc/kubernetes/pki", "/etc/kubernetes/pki/ca.crt", "/var/lib/etcd", "/var/lib/etcd/member/snap/db").forEach(::refused)
  }

  @Test
  fun theMachineConfigurationIsRefused() {
    listOf("/system/state", "/system/state/config.yaml", "/system/state/node-identity.yaml").forEach(::refused)
    assertEquals("it holds the machine configuration", TalosFileGate.refusal("/system/state/config.yaml")?.en())
  }

  @Test
  fun anyPathNamingSecretsIsRefused() {
    listOf(
        "/run/secrets/kubernetes.io/serviceaccount/ca.crt",
        "/var/lib/kubelet/pods/1f0e/volumes/kubernetes.io~secret/tls/tls.crt",
        "/var/lib/kubelet/pods/1f0e/volumes/kubernetes.io~projected/kube-api-access-x/namespace",
        "/opt/app/Secrets.yaml",
        "/var/my-secret-store/a",
      )
      .forEach(::refused)
  }

  @Test
  fun keysAndCredentialsAreRefusedByName() {
    listOf("/etc/ssl/private/server.key", "/var/tls/SERVER.KEY", "/opt/store.p12", "/etc/kubernetes/bootstrap-kubeconfig", "/etc/kubernetes/kubeconfig-kubelet", "/var/talosconfig", "/etc/kubernetes/admin.conf", "/root/.ssh/id_ed25519", "/var/run/x/token", "/etc/shadow").forEach(::refused)
  }

  @Test
  fun aPathCannotBeDressedUp() {
    listOf("/system//secrets", "/system/./secrets/", "/etc/../system/secrets", "system/state", "/System/Secrets", "/var/lib/../lib/etcd", "/etc/kubernetes/pki/../pki/sa.key", "  /system/state  ").forEach(::refused)
    assertEquals("/system/secrets", TalosFileGate.normalize("/etc/../../system//./secrets/"))
    assertEquals("/", TalosFileGate.normalize("../.."))
    assertEquals("/", TalosFileGate.normalize(""))
  }

  @Test
  fun procAndDevCannotLeadAround() {
    listOf("/proc/1/root", "/proc/1/root/system/secrets/etcd/peer.key", "/proc/self/cwd/system/state/config.yaml", "/proc/42/environ", "/proc/42/mem", "/proc/kcore", "/proc/42/fd/3", "/dev", "/dev/sda", "/dev/mapper/root").forEach(::refused)
  }

  @Test
  fun admitGivesTheNormalPathOrThrows() {
    assertEquals("/etc/os-release", TalosFileGate.admit("/etc//./os-release"))
    val e = assertThrows(TalosFileRefused::class.java) { TalosFileGate.admit("/etc/../system/secrets") }
    assertEquals("Lookout does not read /system/secrets: it holds keys or secrets", e.en())
  }

  @Test
  fun aLinkIsResolvedFromItsDirectory() {
    assertEquals("/usr/bin", TalosFileGate.resolve("/", "usr/bin"))
    assertEquals("/etc/ssl", TalosFileGate.resolve("/etc", "/etc/ssl"))
    assertEquals("/system/secrets", TalosFileGate.resolve("/var/run", "../../system/secrets"))
  }

  @Test
  fun aPrivateKeyIsRefusedByContent() {
    listOf("-----BEGIN PRIVATE KEY-----\nMC4C\n-----END PRIVATE KEY-----\n", "-----BEGIN RSA PRIVATE KEY-----\nMIIE", "x\n-----BEGIN EC PRIVATE KEY-----\n", "-----BEGIN ED25519 PRIVATE KEY-----", "-----BEGIN OPENSSH PRIVATE KEY-----").forEach {
      assertEquals("it holds a private key", TalosFileGate.contentRefusal(it)?.en())
    }
  }

  @Test
  fun aMachineConfigurationIsRefusedByContent() {
    val config = "version: v1alpha1\ndebug: false\npersist: true\nmachine:\n    type: controlplane\n    token: abc.def\ncluster:\n    id: x\n"
    assertEquals("it holds the machine configuration", TalosFileGate.contentRefusal(config)?.en())
    assertEquals("it holds the machine configuration", TalosFileGate.contentRefusal("machine:\n  type: worker\ncluster:\n  secret: x\n")?.en())
  }

  @Test
  fun aKubeconfigIsRefusedByContent() {
    val kubeconfig = "apiVersion: v1\nkind: Config\nclusters:\n- name: a\nusers:\n- name: admin\n  user:\n    client-key-data: LS0t\n"
    assertEquals("it holds credentials", TalosFileGate.contentRefusal(kubeconfig)?.en())
    assertEquals("it holds credentials", TalosFileGate.contentRefusal("clusters: []\nusers:\n- user:\n    token: abc\n")?.en())
  }

  @Test
  fun aRegistryLoginIsRefusedByContent() {
    assertEquals("it holds credentials", TalosFileGate.contentRefusal("[plugins.registry.configs.\"ghcr.io\".auth]\n  username = \"me\"\n  password = \"hunter2\"\n")?.en())
  }

  @Test
  fun ordinaryContentIsShown() {
    listOf("NAME=\"Talos\"\nID=talos\n", "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n", "kind: KubeletConfiguration\nclusterDomain: cluster.local\n", "the machine: a note\n", "version = 3\n[plugins]\n  sandbox = \"registry.k8s.io/pause:3.10\"\n", "").forEach {
      assertNull(TalosFileGate.contentRefusal(it)?.en())
    }
  }
}
