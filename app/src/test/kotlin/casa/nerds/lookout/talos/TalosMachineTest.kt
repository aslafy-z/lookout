package casa.nerds.lookout.talos

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.en
import dev.talos.api.machine.Machine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosMachineTest {

  private fun cpu(user: Double, system: Double, idle: Double, iowait: Double = 0.0) = Machine.CPUStat.newBuilder().setUser(user).setSystem(system).setIdle(idle).setIowait(iowait).build()

  private fun stat(total: Machine.CPUStat, cores: Int = 4) =
    Machine.SystemStat.newBuilder().setCpuTotal(total).apply { repeat(cores) { addCpu(total) } }.build()

  private fun stats(total: Machine.CPUStat) = TalosMachine.stats(null, stat(total), null)

  @Test
  fun statsReadLoadCoresAndMemoryInBytes() {
    val s =
      TalosMachine.stats(
        Machine.LoadAvg.newBuilder().setLoad1(0.5).setLoad5(1.25).setLoad15(2.0).build(),
        stat(cpu(10.0, 5.0, 85.0), cores = 8),
        Machine.MemInfo.newBuilder().setMemtotal(8_000_000).setMemavailable(6_000_000).setMemfree(1_000_000).build(),
      )
    assertEquals(0.5, s.load1, 0.0)
    assertEquals(1.25, s.load5, 0.0)
    assertEquals(2.0, s.load15, 0.0)
    assertEquals(8, s.cores)
    assertEquals(8_000_000L * 1024, s.memoryTotal)
    assertEquals(2_000_000L * 1024, s.memoryUsed)
    assertEquals(CpuSample(15.0, 100.0), s.cpu)
  }

  @Test
  fun statsReadTheCacheAndSwap() {
    val s =
      TalosMachine.stats(
        null,
        null,
        Machine.MemInfo.newBuilder().setMemtotal(8_000_000).setMemavailable(6_000_000).setCached(3_000_000).setBuffers(100_000).setSreclaimable(200_000).setSwaptotal(2_000_000).setSwapfree(1_500_000).build(),
      )
    assertEquals(3_300_000L * 1024, s.memoryCache)
    assertEquals(2_000_000L * 1024, s.swapTotal)
    assertEquals(500_000L * 1024, s.swapUsed)
    // Without swap nothing is used of it.
    assertEquals(0L, TalosMachine.stats(null, null, null).swapUsed)
  }

  @Test
  fun aLoadAboveTheCpusIsHighAndOverTwiceThemOverloaded() {
    assertEquals(LoadLevel.OK, LoadLevel.of(32.0, 32))
    assertEquals(LoadLevel.HIGH, LoadLevel.of(32.01, 32))
    assertEquals(LoadLevel.HIGH, LoadLevel.of(64.0, 32))
    assertEquals(LoadLevel.OVERLOADED, LoadLevel.of(149.0, 32))
    // Without a CPU count or a load there is nothing to compare.
    assertEquals(LoadLevel.OK, LoadLevel.of(149.0, 0))
    assertEquals(LoadLevel.OK, LoadLevel.of(null, 32))
    val busy = TalosMachine.stats(Machine.LoadAvg.newBuilder().setLoad1(9.0).build(), stat(cpu(10.0, 5.0, 85.0), cores = 4), null)
    assertEquals(LoadLevel.OVERLOADED, busy.loadLevel)
  }

  @Test
  fun statsWithoutAnswersAreZeroAndTellNoCpu() {
    val s = TalosMachine.stats(null, null, null)
    assertNull(s.cpu)
    assertEquals(0, s.cores)
    assertEquals(0L, s.memoryUsed)
    assertNull(s.cpuUsageSince(s))
  }

  @Test
  fun cpuUsageIsTheBusyShareBetweenTwoReadings() {
    val before = stats(cpu(user = 100.0, system = 50.0, idle = 850.0))
    val after = stats(cpu(user = 115.0, system = 55.0, idle = 920.0, iowait = 10.0))
    assertEquals(0.2, after.cpuUsageSince(before)!!, 1e-9)
  }

  @Test
  fun cpuUsageNeedsTwoReadingsThatMoved() {
    val one = stats(cpu(100.0, 50.0, 850.0))
    assertNull(one.cpuUsageSince(null))
    assertNull(one.cpuUsageSince(one))
    // Counters that went back: the machine rebooted between the readings.
    assertNull(stats(cpu(1.0, 1.0, 5.0)).cpuUsageSince(one))
  }

  private fun process(pid: Int, command: String, cpu: Double, rss: Long, executable: String = "", args: String = "") =
    Machine.ProcessInfo.newBuilder().setPid(pid).setCommand(command).setState("S").setThreads(3).setCpuTime(cpu).setResidentMemory(rss).setExecutable(executable).setArgs(args).build()

  @Test
  fun processesTakeTheirNameFromTheCommandThenTheExecutableThenTheArguments() {
    val list = TalosMachine.processes(listOf(process(1, "init", 1.0, 10), process(2, "", 1.0, 10, executable = "/usr/bin/kubelet"), process(3, "", 1.0, 10, args = "/bin/containerd --address /run/x")))
    assertEquals(listOf("init", "kubelet", "containerd"), list.map { it.name })
    assertEquals(TalosProcess(1, "init", "S", 3, 1.0, 10, ""), list[0])
  }

  @Test
  fun theArgumentsOfAProcessShowNoCredential() {
    fun shown(arguments: String) = TalosMachine.processes(listOf(process(1, "web", 1.0, 10, args = arguments))).single().args
    assertEquals("/web --db postgres://<hidden>@db/web --password <hidden> --token=<hidden> -v", shown("/web --db postgres://web:s3cret@db/web --password s3cret --token=s3cret -v"))
    assertEquals("longer than what it was, and whole", "/web --db p://<hidden>@db", shown("/web --db p://a:b@db"))
    val kubelet = "/usr/local/bin/kubelet --kubeconfig=/etc/kubernetes/kubeconfig-kubelet --tls-private-key-file=/pki/kubelet.key  --v=2"
    assertEquals(kubelet, shown(kubelet))
  }

  @Test
  fun processesSortByMemoryOrCpuHeaviestFirst() {
    val list = TalosMachine.processes(listOf(process(7, "a", 5.0, 100), process(3, "b", 9.0, 50), process(5, "c", 5.0, 300), process(1, "d", 0.0, 100)))
    assertEquals(listOf(5, 1, 7, 3), TalosMachine.sorted(list, ProcessSort.MEMORY).map { it.pid })
    assertEquals(listOf(3, 5, 7, 1), TalosMachine.sorted(list, ProcessSort.CPU).map { it.pid })
  }

  @Test
  fun cpuTimeReadsAsSecondsMinutesOrHours() {
    assertEquals("0.71 s", TalosMachine.cpuTime(0.71))
    assertEquals("12 min 03 s", TalosMachine.cpuTime(723.4))
    assertEquals("3 h 12 min", TalosMachine.cpuTime(3 * 3600 + 12 * 60 + 59.0))
  }

  private fun record(proto: String, ip: String, port: Int, remoteIp: String = "", remotePort: Int = 0, state: Machine.ConnectRecord.State = Machine.ConnectRecord.State.LISTEN, name: String = "", pid: Int = 0) =
    Machine.ConnectRecord.newBuilder()
      .setL4Proto(proto)
      .setLocalip(ip)
      .setLocalport(port)
      .setRemoteip(remoteIp)
      .setRemoteport(remotePort)
      .setState(state)
      .setProcess(Machine.ConnectRecord.Process.newBuilder().setName(name).setPid(pid))
      .build()

  @Test
  fun socketsShowAddressesProcessAndState() {
    val list =
      TalosMachine.sockets(
        listOf(
          record("tcp", "10.5.0.2", 41000, "10.5.0.3", 2380, Machine.ConnectRecord.State.ESTABLISHED, "etcd", 300),
          record("tcp6", "::", 50000, "::", 0, name = "apid", pid = 120),
          record("udp", "127.0.0.53", 53, "0.0.0.0", 0, Machine.ConnectRecord.State.CLOSE),
          record("tcp", "0.0.0.0", 10250, name = "kubelet", pid = 200),
        )
      )
    assertEquals(
      listOf(
        TalosSocket("udp", "127.0.0.53:53", null, "", null, null),
        TalosSocket("tcp", "0.0.0.0:10250", null, "LISTEN", "kubelet", 200),
        TalosSocket("tcp6", "[::]:50000", null, "LISTEN", "apid", 120),
        TalosSocket("tcp", "10.5.0.2:41000", "10.5.0.3:2380", "ESTABLISHED", "etcd", 300),
      ),
      list,
    )
  }

  @Test
  fun anUnboundPortIsAStar() {
    assertEquals("0.0.0.0:*", TalosMachine.address("0.0.0.0", 0))
    assertEquals("[fe80::1]:443", TalosMachine.address("fe80::1", 443))
  }

  private val MIB = 1L shl 20

  private fun mount(on: String, size: Long, available: Long, filesystem: String = "/dev/sda4") = Machine.MountStat.newBuilder().setMountedOn(on).setSize(size).setAvailable(available).setFilesystem(filesystem).build()

  @Test
  fun mountsComeFullestFirstWithoutKernelFilesystems() {
    val list = TalosMachine.mounts(listOf(mount("/run", 1000 * MIB, 1000 * MIB, "tmpfs"), mount("/proc", 0, 0, "proc"), mount("/var", 1000 * MIB, 100 * MIB), mount("/opt", 1000 * MIB, 500 * MIB)))
    assertEquals(listOf("/var", "/opt", "/run"), list.map { it.mountedOn })
    assertEquals(900 * MIB, list[0].used)
    assertEquals(0.9, list[0].fill, 1e-9)
  }

  @Test
  fun aMountInMemoryIsIdleUntilItIsNearlyFull() {
    val list = TalosMachine.mounts(listOf(mount("/run", 1000 * MIB, 900 * MIB, "tmpfs"), mount("/system", 1000 * MIB, 100 * MIB, "tmpfs"), mount("/var", 1000 * MIB, 990 * MIB), mount("/etc", 8 * MIB, 7 * MIB, "overlay")))
    assertEquals(listOf("/run"), list.filter { it.idle }.map { it.mountedOn })
  }

  /** The shape of a worker that runs a hundred pods on Ceph volumes: 547 mounts, a dozen of them worth a line. */
  @Test
  fun mountsOfAMachineThatRunsPodsAreToldOncePerFilesystem() {
    val pod = "/var/lib/kubelet/pods/11111111-2222-3333-4444-555555555555"
    val sandbox = "/run/containerd/io.containerd.grpc.v1.cri/sandboxes/" + "ab".repeat(32)
    val container = "/run/containerd/io.containerd.runtime.v2.task/k8s.io/" + "cd".repeat(32)
    val rbdGlobal = "/var/lib/kubelet/plugins/kubernetes.io/csi/rook-ceph.rbd.csi.ceph.com/" + "ef".repeat(32) + "/globalmount/0001-0009-rook-ceph-0000000000000004-aaaaaaaa"
    val cephfs = "csi-cephfs-node@00000000-0000-0000-0000-000000000000.ceph-filesystem=/volumes/csi/csi-vol-1/2"
    val list =
      TalosMachine.mounts(
        listOf(
          mount("/", 128 * 1024, 0, "overlay"),
          mount("/dev", 64_000 * MIB, 64_000 * MIB, "devtmpfs"),
          mount("/run", 64_000 * MIB, 63_990 * MIB, "tmpfs"),
          mount("/var", 500_000 * MIB, 285_000 * MIB, "/dev/sda6"),
          mount("/var/mnt/state", 500_000 * MIB, 285_000 * MIB, "/dev/sda6"),
          mount("/opt", 500_000 * MIB, 285_000 * MIB, "overlay"),
          mount("$container/rootfs", 500_000 * MIB, 285_000 * MIB, "overlay"),
          mount("$sandbox/shm", 64 * MIB, 64 * MIB, "shm"),
          mount("$pod/volumes/kubernetes.io~projected/kube-api-access-abcde", 3_000 * MIB, 3_000 * MIB, "tmpfs"),
          mount("$pod/volumes/kubernetes.io~secret/tls", 3_000 * MIB, 3_000 * MIB, "tmpfs"),
          mount("$pod/volumes/kubernetes.io~empty-dir/cache", 256 * MIB, 10 * MIB, "tmpfs"),
          mount(rbdGlobal, 10_000 * MIB, 4_000 * MIB, "/dev/rbd0"),
          mount("$pod/volumes/kubernetes.io~csi/pvc-aaaaaaaa/mount", 10_000 * MIB, 4_000 * MIB, "/dev/rbd0"),
          mount("/var/lib/kubelet/plugins/kubernetes.io/csi/rook-ceph.cephfs.csi.ceph.com/" + "01".repeat(32) + "/globalmount", 13_000_000 * MIB, 2_000_000 * MIB, cephfs),
          mount("$pod/volumes/kubernetes.io~csi/pvc-bbbbbbbb/mount", 13_000_000 * MIB, 2_000_000 * MIB, cephfs),
        )
      )
    assertEquals(
      listOf(
        // A memory volume of a pod shows once it is nearly full.
        "$pod/volumes/kubernetes.io~empty-dir/cache",
        "$pod/volumes/kubernetes.io~csi/pvc-bbbbbbbb/mount",
        "$pod/volumes/kubernetes.io~csi/pvc-aaaaaaaa/mount",
        // /opt is an overlay over /var and repeats its numbers: /var alone is listed.
        "/var",
        "/run",
        "/dev",
      ),
      list.map { it.mountedOn },
    )
    assertEquals(listOf(true, false, false, false, false, false), list.map { it.nearlyFull })
    // A volume is named after what its pod path holds; a memory volume and a path of the machine are not.
    assertEquals(listOf(null, "pvc-bbbbbbbb", "pvc-aaaaaaaa", null, null, null), list.map { it.volume })
  }

  @Test
  fun aVolumeIsNamedFromAnyOfItsPathsAndOnlyUnderTheKubelet() {
    val pod = "/var/lib/kubelet/pods/11111111-2222-3333-4444-555555555555"
    val staged = "/var/lib/kubelet/plugins/kubernetes.io/csi/driver.example/" + "ab".repeat(32) + "/globalmount"
    val list =
      TalosMachine.mounts(
        listOf(
          // Staged at a path shorter than the pod's: the name still comes from the pod's path.
          mount("/var/lib/kubelet/plugins/kubernetes.io/csi/pv/x", 10 * MIB, 4 * MIB, "/dev/rbd1"),
          mount("$pod/volumes/kubernetes.io~csi/pvc-cccccccc/mount", 10 * MIB, 4 * MIB, "/dev/rbd1"),
          // Staged only, no pod mounts it yet: its hash names nothing, the path stays.
          mount(staged, 20 * MIB, 4 * MIB, "/dev/rbd2"),
          // A local volume has a path of the machine, shorter and more telling than its name.
          mount("/var/mnt/disk1", 30 * MIB, 4 * MIB, "/dev/sdb1"),
          mount("$pod/volumes/kubernetes.io~local-volume/local-pv-1", 30 * MIB, 4 * MIB, "/dev/sdb1"),
        )
      )
    assertEquals(listOf("/var/mnt/disk1" to null, staged to null, "/var/lib/kubelet/plugins/kubernetes.io/csi/pv/x" to "pvc-cccccccc"), list.map { it.mountedOn to it.volume })
    assertEquals("data", TalosMachine.volumeOf("$pod/volumes/kubernetes.io~nfs/data"))
    assertNull(TalosMachine.volumeOf("$pod/volume-subpaths/pvc-cccccccc/app/0"))
    assertNull(TalosMachine.volumeOf("/var/lib/kubelet"))
  }

  @Test
  fun anOverlayWithNumbersOfItsOwnStaysListed() {
    val list = TalosMachine.mounts(listOf(mount("/var", 1000 * MIB, 100 * MIB), mount("/opt", 1000 * MIB, 100 * MIB, "overlay"), mount("/usr/local", 50 * MIB, 20 * MIB, "overlay")))
    assertEquals(listOf("/var", "/usr/local"), list.map { it.mountedOn })
  }

  @Test
  fun aMountIsFlaggedAbove85Percent() {
    assertTrue(TalosMount("/var", "x", 1000, 149).nearlyFull)
    assertFalse(TalosMount("/var", "x", 1000, 150).nearlyFull)
    assertFalse(TalosMount("/proc", "proc", 0, 0).nearlyFull)
  }

  private fun info(relative: String, dir: Boolean = false, size: Long = 0, link: String = "") = Machine.FileInfo.newBuilder().setRelativeName(relative).setName(relative).setIsDir(dir).setSize(size).setLink(link).build()

  @Test
  fun entriesLeaveTheDirectoryItselfOutAndPutDirectoriesFirst() {
    val list = TalosMachine.entries("/etc", listOf(info(".", dir = true), info("hosts", size = 154), info("cri", dir = true), info("ca-certificates", link = "/etc/ssl")))
    assertEquals(listOf("cri", "ca-certificates", "hosts"), list.map { it.name })
    assertEquals(TalosFileEntry("hosts", "/etc/hosts", false, 154, null, null), list[2])
    assertEquals("/etc/ssl", list[1].target)
    assertEquals("/etc/cri", list[0].target)
  }

  @Test
  fun entriesThatHoldCredentialsSayWhyAndAreNotRefused() {
    val list = TalosMachine.entries("/system", listOf(info(".", dir = true), info("secrets", dir = true), info("state", dir = true), info("run", dir = true)))
    assertEquals(listOf("run" to null, "secrets" to "it holds keys or secrets", "state" to "it holds the machine configuration"), list.map { it.name to it.credentials?.en() })
    assertTrue(list.all { it.refused == null })
  }

  @Test
  fun aDeviceEntryIsRefusedAndCarriesNoOtherMark() {
    val list = TalosMachine.entries("/", listOf(info(".", dir = true), info("dev", dir = true), info("disk", link = "/dev/sda"), info("etc", dir = true)))
    assertEquals(listOf("dev" to "devices are not files to read", "etc" to null, "disk" to "devices are not files to read"), list.map { it.name to it.refused?.en() })
    assertTrue(list.all { it.credentials == null })
  }

  @Test
  fun aLinkToCredentialsIsMarkedAsCredentials() {
    val list = TalosMachine.entries("/var/run", listOf(info(".", dir = true), info("certs", link = "../../system/secrets/kubernetes"), info("bin", link = "../usr/bin")))
    assertEquals("it holds keys or secrets", list.first { it.name == "certs" }.credentials?.en())
    assertNull(list.first { it.name == "certs" }.refused)
    assertNull(list.first { it.name == "bin" }.credentials)
    assertEquals("/var/usr/bin", list.first { it.name == "bin" }.target)
  }

  @Test
  fun devicesPipesAndSocketsAreNotFiles() {
    assertFalse(TalosMachine.isSpecial("644".toInt(8)))
    // Go's os.FileMode: a symbolic link and a directory are not special, a device, a pipe and a socket are.
    assertFalse(TalosMachine.isSpecial((1 shl 27) or "777".toInt(8)))
    assertFalse(TalosMachine.isSpecial((1 shl 31) or "755".toInt(8)))
    assertTrue(TalosMachine.isSpecial((1 shl 26) or "660".toInt(8)))
    assertTrue(TalosMachine.isSpecial((1 shl 25) or "600".toInt(8)))
    assertTrue(TalosMachine.isSpecial((1 shl 24) or "600".toInt(8)))
  }

  @Test
  fun aFileIsShownAsTextAndSaysWhenItWasCut() {
    val f = TalosMachine.file("/etc/os-release", 9, "ID=talos\n".toByteArray(), complete = true)
    assertEquals(TalosPath.File("/etc/os-release", 9, FileContent.Text("ID=talos\n", 9, false)), f)
    val big = TalosMachine.file("/var/log/big", 1L shl 20, ByteArray(TalosFileGate.READ_CAP + 100) { 'a'.code.toByte() }, complete = false) as TalosPath.File
    assertEquals(TalosFileGate.READ_CAP, (big.content as FileContent.Text).bytes)
    assertTrue(big.content.truncated)
  }

  @Test
  fun aBinaryFileIsAFileWithoutAView() {
    val f = TalosMachine.file("/usr/bin/runc", 6, byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 0, 0), complete = true)
    assertEquals(TalosPath.File("/usr/bin/runc", 6, FileContent.Binary(FileType(FileKind.BINARY, "application/octet-stream"))), f)
  }

  @Test
  fun anImageIsKeptWholeForItsPreviewAndLeftOutWhenItWasCut() {
    val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)
    val whole = (TalosMachine.file("/var/cover.jpg", 12, png, complete = true) as TalosPath.File).content as FileContent.Image
    assertEquals("image/png", whole.type.mime)
    assertEquals(12, whole.bytes?.size)
    val cut = (TalosMachine.file("/var/cover.png", 64L shl 20, png, complete = false) as TalosPath.File).content as FileContent.Image
    assertEquals(null, cut.bytes)
  }

  private fun locked(path: String, text: String) = ((TalosMachine.file(path, text.length.toLong(), text.toByteArray(), complete = true) as TalosPath.File).content as? FileContent.Credentials)?.why?.en()

  @Test
  fun aKeyUnderAnOrdinaryNameIsHeldBackUntilTheUnlock() {
    val key = "-----BEGIN EC PRIVATE KEY-----\nMHc\n"
    assertEquals("it holds a private key", locked("/var/data/notes.txt", key))
    // Nothing of the text stays in what is handed back before the unlock.
    assertEquals(TalosPath.File("/var/data/notes.txt", 35, FileContent.Credentials(raw("it holds a private key"), FileType(FileKind.TEXT, "text/plain"))), (TalosMachine.file("/var/data/notes.txt", 35, key.toByteArray(), complete = true) as TalosPath.File).let { it.copy(content = (it.content as FileContent.Credentials).let { c -> c.copy(why = raw(c.why.en())) }) })
    val shown = TalosMachine.file("/var/data/notes.txt", 35, key.toByteArray(), complete = true, unlocked = true) as TalosPath.File
    assertEquals(FileContent.Text(key, 35, false), shown.content)
  }

  /** The files below are the kinds a machine was given to read on a local Talos cluster, under names the path rules let through. */
  @Test
  fun whatAFileHoldsIsToldWhateverItIsCalled() {
    fun why(name: String, text: String) = locked("/var/lookout-depth/$name", text)
    assertEquals("it holds a private key", why("notes.pem", "-----BEGIN PRIVATE KEY-----\nMC4CAQAwBQYDK2VwBCIEIA\n-----END PRIVATE KEY-----\n"))
    assertEquals(
      "it holds a key or a login",
      why("cluster-access.yaml", "apiVersion: v1\nclusters:\n- cluster:\n    server: https://127.0.0.1:6443\n  name: kind\nusers:\n- name: kind\n  user:\n    client-certificate-data: LS0t\n    client-key-data: LS0t\n"),
    )
    assertEquals("it holds the machine configuration", why("node.yaml", "version: v1alpha1\nmachine:\n  type: worker\n  token: abcdef.0123456789abcdef\ncluster:\n  id: test\n"))
    assertEquals("it holds a key or a login", why("registry.toml", "[plugins.\"io.containerd.grpc.v1.cri\".registry.configs.\"registry.example\".auth]\n  username = \"robot\"\n  password = \"not-a-real-password\"\n"))
    assertEquals(null, why("plain.txt", "a plain file\n"))
  }

}
