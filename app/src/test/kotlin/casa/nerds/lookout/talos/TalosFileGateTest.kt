package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TalosFileGateTest {

  /** A path that names credentials: marked, and never refused for it. */
  private fun credentials(path: String) {
    assertNotNull("$path should be credentials", TalosFileGate.credentials(path)?.en())
    assertNull("$path should not be refused", TalosFileGate.refusal(path)?.en())
  }

  private fun read(path: String) {
    assertNull("$path should be read", TalosFileGate.refusal(path)?.en())
    assertNull("$path should not be credentials", TalosFileGate.credentials(path)?.en())
  }

  @Test
  fun ordinaryPathsAreRead() {
    listOf("/", "/etc", "/etc/os-release", "/etc/hosts", "/etc/resolv.conf", "/etc/cri/containerd.toml", "/etc/kubernetes/kubelet.yaml", "/var/log", "/var/lib/kubelet/config.yaml", "/proc/meminfo", "/proc/1/status", "/sys/class/net", "/usr/bin", "/system/run", "/etc/ssl/certs/ca-certificates").forEach(::read)
  }

  @Test
  fun theSecretsTreesAreCredentials() {
    listOf("/system/secrets", "/system/secrets/etcd/peer.crt", "/var/lib/kubelet/pki", "/var/lib/kubelet/pki/kubelet-client-current.pem", "/etc/kubernetes/pki", "/etc/kubernetes/pki/ca.crt", "/var/lib/etcd", "/var/lib/etcd/member/snap/db").forEach(::credentials)
  }

  @Test
  fun theMachineConfigurationIsCredentials() {
    listOf("/system/state", "/system/state/config.yaml", "/system/state/node-identity.yaml").forEach(::credentials)
    assertEquals("it holds the machine configuration", TalosFileGate.credentials("/system/state/config.yaml")?.en())
  }

  @Test
  fun anyPathNamingSecretsIsCredentials() {
    listOf(
        "/run/secrets/kubernetes.io/serviceaccount/ca.crt",
        "/var/lib/kubelet/pods/1f0e/volumes/kubernetes.io~secret/tls/tls.crt",
        "/var/lib/kubelet/pods/1f0e/volumes/kubernetes.io~projected/kube-api-access-x/namespace",
        "/opt/app/Secrets.yaml",
        "/var/my-secret-store/a",
      )
      .forEach(::credentials)
  }

  @Test
  fun keysAndCredentialsAreToldByName() {
    listOf("/etc/ssl/private/server.key", "/var/tls/SERVER.KEY", "/opt/store.p12", "/etc/kubernetes/bootstrap-kubeconfig", "/etc/kubernetes/kubeconfig-kubelet", "/var/talosconfig", "/etc/kubernetes/admin.conf", "/root/.ssh/id_ed25519", "/var/run/x/token", "/etc/shadow").forEach(::credentials)
  }

  @Test
  fun aPathCannotBeDressedUp() {
    listOf("/system//secrets", "/system/./secrets/", "/etc/../system/secrets", "system/state", "/System/Secrets", "/var/lib/../lib/etcd", "/etc/kubernetes/pki/../pki/sa.key", "  /system/state  ").forEach(::credentials)
    assertEquals("/system/secrets", TalosFileGate.normalize("/etc/../../system//./secrets/"))
    assertEquals("/", TalosFileGate.normalize("../.."))
    assertEquals("/", TalosFileGate.normalize(""))
  }

  @Test
  fun procAndDevCannotLeadAround() {
    listOf("/proc/1/root", "/proc/1/root/system/secrets/etcd/peer.key", "/proc/self/cwd/system/state/config.yaml", "/proc/42/environ", "/proc/self/environ", "/proc/42/fd").forEach(::credentials)
  }

  @Test
  fun rawMemoryIsRefused() {
    listOf("/proc/kcore", "/PROC/KCORE", "/proc/42/mem", "/proc/self/mem", "/proc/42/task/43/mem", "/proc/1/root/proc/kcore", "/proc/1/root/proc/42/mem", "/proc/self/cwd/proc/kcore").forEach {
      assertEquals("$it", "raw memory is not a file to read", TalosFileGate.refusal(it)?.en())
    }
  }

  @Test
  fun openDescriptorsAreRefused() {
    listOf("/proc/42/fd/3", "/proc/self/fd/0", "/proc/42/task/43/fd/1", "/proc/1/root/proc/42/fd/3", "/proc/42/fd/3/x").forEach {
      assertEquals("$it", "open descriptors are not files to read", TalosFileGate.refusal(it)?.en())
    }
  }

  @Test
  fun theirNeighboursAreNotRefused() {
    listOf("/proc/42/fd", "/proc/42/fdinfo/3", "/proc/42/environ", "/proc/meminfo", "/proc/42/maps", "/proc/42/root/var/mem", "/var/lib/mem", "/opt/fd/3", "/proc/42/smem").forEach {
      assertNull("$it should not be refused", TalosFileGate.refusal(it))
    }
  }

  @Test
  fun rawMemoryAndDescriptorsGetNoAction() {
    listOf("/proc/kcore", "/proc/42/mem", "/proc/42/fd/3").forEach { path ->
      FileKind.entries.forEach { kind -> assertEquals("$path as $kind", FileActions.NONE, TalosFileGate.actions(path, kind)) }
      assertThrows(TalosFileRefused::class.java) { TalosFileGate.admit(path) }
    }
    assertEquals(FileActions.NONE, TalosFileGate.actions("/var/run/core", FileKind.BINARY, target = "/proc/kcore"))
    assertEquals(FileActions.NONE, TalosFileGate.actions("/var/run/sock", FileKind.TEXT, target = "/proc/1/fd/4"))
  }

  @Test
  fun devicesAreRefused() {
    listOf("/dev", "/dev/sda", "/dev/mapper/root", "/etc/../dev/null", "/proc/1/root/dev/sda").forEach { assertEquals("devices are not files to read", TalosFileGate.refusal(it)?.en()) }
    listOf("/system/secrets/etcd/ca.key", "/var/lib/etcd/member/snap/db", "/root/.ssh/id_rsa", "/proc/1/environ", "/var/device", "/etc/dev").forEach { assertNull("$it should not be refused", TalosFileGate.refusal(it)) }
  }

  @Test
  fun admitGivesTheNormalPathOrThrows() {
    assertEquals("/etc/os-release", TalosFileGate.admit("/etc//./os-release"))
    assertEquals("/system/secrets", TalosFileGate.admit("/etc/../system/secrets"))
    val e = assertThrows(TalosFileRefused::class.java) { TalosFileGate.admit("/etc/../dev/sda") }
    assertEquals("Lookout does not read /dev/sda: devices are not files to read", e.en())
  }

  @Test
  fun aLinkIsResolvedFromItsDirectory() {
    assertEquals("/usr/bin", TalosFileGate.resolve("/", "usr/bin"))
    assertEquals("/etc/ssl", TalosFileGate.resolve("/etc", "/etc/ssl"))
    assertEquals("/system/secrets", TalosFileGate.resolve("/var/run", "../../system/secrets"))
  }

  @Test
  fun aPrivateKeyIsToldByContent() {
    listOf("-----BEGIN PRIVATE KEY-----\nMC4C\n-----END PRIVATE KEY-----\n", "-----BEGIN RSA PRIVATE KEY-----\nMIIE", "x\n-----BEGIN EC PRIVATE KEY-----\n", "-----BEGIN ED25519 PRIVATE KEY-----", "-----BEGIN OPENSSH PRIVATE KEY-----").forEach {
      assertEquals("it holds a private key", TalosFileGate.contentCredentials(it)?.en())
    }
  }

  @Test
  fun aMachineConfigurationIsToldByContent() {
    val config = "version: v1alpha1\ndebug: false\npersist: true\nmachine:\n    type: controlplane\n    token: abc.def\ncluster:\n    id: x\n"
    assertEquals("it holds the machine configuration", TalosFileGate.contentCredentials(config)?.en())
    assertEquals("it holds the machine configuration", TalosFileGate.contentCredentials("machine:\n  type: worker\ncluster:\n  secret: x\n")?.en())
  }

  @Test
  fun aKubeconfigIsToldByContent() {
    val kubeconfig = "apiVersion: v1\nkind: Config\nclusters:\n- name: a\nusers:\n- name: admin\n  user:\n    client-key-data: LS0t\n"
    assertEquals("it holds a key or a login", TalosFileGate.contentCredentials(kubeconfig)?.en())
    assertEquals("it holds a key or a login", TalosFileGate.contentCredentials("clusters: []\nusers:\n- user:\n    token: abc\n")?.en())
  }

  @Test
  fun aRegistryLoginIsToldByContent() {
    assertEquals("it holds a key or a login", TalosFileGate.contentCredentials("[plugins.registry.configs.\"ghcr.io\".auth]\n  username = \"me\"\n  password = \"hunter2\"\n")?.en())
  }

  @Test
  fun ordinaryContentIsShown() {
    listOf("NAME=\"Talos\"\nID=talos\n", "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n", "kind: KubeletConfiguration\nclusterDomain: cluster.local\n", "the machine: a note\n", "version = 3\n[plugins]\n  sandbox = \"registry.k8s.io/pause:3.10\"\n", "").forEach {
      assertNull(TalosFileGate.contentCredentials(it)?.en())
    }
  }

  @Test
  fun aDeviceGetsNoAction() {
    listOf("/dev/sda", "/dev/mapper/root").forEach { path ->
      FileKind.entries.forEach { kind -> assertEquals("$path as $kind", FileActions.NONE, TalosFileGate.actions(path, kind)) }
    }
    assertEquals(FileActions.NONE, TalosFileGate.actions("/var/data/disk", FileKind.BINARY, target = "/dev/sda"))
  }

  @Test
  fun credentialsKeepEveryActionBehindTheUnlock() {
    listOf("/system/secrets/etcd/peer.crt", "/var/lib/kubelet/pki/kubelet.key", "/etc/kubernetes/kubeconfig-kubelet", "/root/.ssh/id_rsa", "/system/state/config.yaml").forEach { path ->
      val text = TalosFileGate.actions(path, FileKind.TEXT)
      assertEquals("$path", FileActions(preview = true, export = true, unlock = true, credentials = text.credentials), text)
      assertNotNull("$path", text.credentials)
      val bytes = TalosFileGate.actions(path, FileKind.BINARY)
      assertEquals("$path", FileActions(preview = false, export = true, unlock = true, credentials = bytes.credentials), bytes)
      assertNotNull("$path", bytes.credentials)
    }
    assertEquals("it holds a key or a login", TalosFileGate.actions("/root/.ssh/id_rsa", FileKind.TEXT).credentials?.en())
  }

  @Test
  fun aLinkToCredentialsIsCredentials() {
    val link = TalosFileGate.actions("/var/data/cover.jpg", FileKind.IMAGE, target = "/system/secrets/etcd/ca.key")
    assertEquals("it holds keys or secrets", link.credentials?.en())
    assertEquals(true, link.unlock)
    assertEquals(true, link.export)
    assertEquals(FileActions(preview = true, export = true, unlock = true), TalosFileGate.actions("/var/data/cover.jpg", FileKind.IMAGE, target = "/var/other/cover.jpg"))
  }

  @Test
  fun textLeavesWithoutTheUnlockAndBytesOnlyWithIt() {
    assertEquals(FileActions(preview = true, export = true, unlock = false), TalosFileGate.actions("/etc/os-release", FileKind.TEXT))
    assertEquals(FileActions(preview = true, export = true, unlock = true), TalosFileGate.actions("/var/data/cover.jpg", FileKind.IMAGE))
    assertEquals(FileActions(preview = false, export = true, unlock = true), TalosFileGate.actions("/var/data/01.flac", FileKind.BINARY))
  }

  @Test
  fun aFileThatTurnedOutNotToBeTextTakesTheUnlockBeforeItLeaves() {
    val bytes = Received(10, text = false, credentials = null)
    val text = Received(10, text = true, credentials = null)
    assertEquals(true, TalosFileGate.unlockAfter(bytes, asked = false))
    assertEquals(false, TalosFileGate.unlockAfter(bytes, asked = true))
    assertEquals(false, TalosFileGate.unlockAfter(text, asked = false))
    // The unlock taken on the way for the credentials found in it stands for the file.
    assertEquals(false, TalosFileGate.unlockAfter(Received(10, text = false, credentials = raw("it holds a private key")), asked = false))
  }

  @Test
  fun theScannerJudgesATextInPiecesAsItJudgesItWhole() {
    val texts =
      listOf(
        "-----BEGIN PRIVATE KEY-----\nMC4\n-----END PRIVATE KEY-----\n",
        "apiVersion: v1\nclusters:\n- cluster:\n    server: https://127.0.0.1:6443\nusers:\n- name: kind\n  user:\n    client-key-data: LS0t\n",
        "version: v1alpha1\nmachine:\n  type: worker\ncluster:\n  id: test\n",
        "[auth]\n  username = \"robot\"\n  password = \"not-a-real-password\"\n",
        "a plain file\nmachine: one\npassword is a word\n",
        "users:\r\nclusters:\r\n  token: abc\r\n",
      )
    texts.forEach { text ->
      val whole = TalosFileGate.contentCredentials(text)?.en()
      (1..7).forEach { size ->
        val scanner = TalosFileGate.Scanner()
        text.chunked(size).forEach(scanner::feed)
        assertEquals("in pieces of $size: $text", whole, scanner.finish()?.en())
      }
    }
  }

  @Test
  fun aKeyInALineWithoutAnEndIsStillFound() {
    val scanner = TalosFileGate.Scanner()
    val filler = "x".repeat(50_000)
    scanner.feed(filler)
    scanner.feed(filler + "-----BEGIN RSA PRIV")
    scanner.feed("ATE KEY-----" + filler)
    scanner.feed(filler)
    assertEquals("it holds a private key", scanner.finish()?.en())
  }
}
