package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.machines.FolderCount
import casa.nerds.lookout.ui.machines.entrySize
import java.util.Collections
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import dev.talos.api.machine.Machine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSizesTest {
  private fun dir(path: String) = TalosFileEntry(path.substringAfterLast('/'), path, isDir = true, size = 4096, link = null, refused = null)

  private fun file(path: String, size: Long, link: String? = null) = TalosFileEntry(path.substringAfterLast('/'), path, isDir = false, size = size, link = link, refused = null)

  @Test
  fun whatIsOnlyMountedIsNotCounted() {
    assertEquals("volumes are mounted there", FolderSizes.leftOut("/var/lib/kubelet/plugins")!!.en())
    assertEquals("nothing there is on a disk", FolderSizes.leftOut("/proc")!!.en())
    assertNull(FolderSizes.leftOut("/var/lib/kubelet"))
    assertTrue(listOf("/", "/var", "/var/lib", "/var/lib/kubelet", PODS, POD, "$POD/volumes").all(FolderSizes::partial))
    assertFalse(FolderSizes.partial("/var/lib/containerd"))
    assertFalse("a name that only starts the same", FolderSizes.partial("/var/li"))
    val entries = listOf(dir("/proc"), dir("/var"), file("/init", 1), TalosFileEntry("dev", "/dev", isDir = true, size = 0, link = null, refused = raw("a device")))
    assertEquals(listOf("/var"), FolderSizes.counted(entries).map { it.path })
  }

  // The walk of a share across the network has no deadline: a page opened under such a folder leaves it out too.
  @Test
  fun whatIsUnderAFolderLeftOutIsLeftOutToo() {
    listOf("/proc/1", "/run/containerd/io.containerd.runtime.v2.task", "/var/lib/kubelet/plugins/kubernetes.io/csi", "$POD/volumes/kubernetes.io~csi", "$POD/volumes/kubernetes.io~nfs/media", "$POD/volume-subpaths")
      .forEach { assertNotNull(it, FolderSizes.leftOut(it)) }
    listOf("/var/lib/kubelet/plugins_registry", "/runtime", PODS, POD, "$POD/volumes", "$POD/volumes/kubernetes.io~empty-dir/cache", "$POD/containers").forEach { assertNull(it, FolderSizes.leftOut(it)) }
  }

  // They are on the disk of the machine, and may be what fills it.
  @Test
  fun theEmptyDirVolumesOfPodsAreCounted() = runTest {
    val lists =
      mapOf(
        PODS to listOf(dir(POD)),
        POD to listOf(dir("$POD/containers"), dir("$POD/volumes"), dir("$POD/volume-subpaths"), file("$POD/etc-hosts", 3)),
        "$POD/volumes" to listOf(dir("$POD/volumes/kubernetes.io~csi"), dir("$POD/volumes/kubernetes.io~empty-dir")),
      )
    val walked = mutableListOf<String>()
    val size =
      FolderSizes.of(PODS, list = { lists.getValue(it) }) {
        walked += it
        mapOf("$POD/containers" to 40L, "$POD/volumes/kubernetes.io~empty-dir" to 900L)[it]
      }
    assertEquals(943L, size)
    assertEquals(listOf("$POD/containers", "$POD/volumes/kubernetes.io~empty-dir"), walked)
  }

  // Talos drops a folder whose name starts the next one's (lib, libexec) from the total it gives.
  @Test
  fun aFolderHoldsAtLeastWhatTheMachineCounted() {
    assertEquals("\u2265 700 B", entrySize(dir("/usr"), 700)?.en())
    assertEquals("5 B", entrySize(file("/usr/note", 5), null)?.en())
    assertNull("not counted yet", entrySize(dir("/usr"), null))
    assertNull("the machine cannot read it", entrySize(dir("/usr"), FolderCount.UNREAD))
  }

  @Test
  fun theLargestComesFirst() {
    val entries = listOf(dir("/var/lib"), file("/var/lock", 11, link = "../run/lock"), dir("/var/log"), dir("/var/mnt"), file("/var/big.img", 500))
    val sizes = mapOf("/var/lib" to 100L, "/var/log" to 900L)
    assertEquals(listOf("log", "big.img", "lib", "lock", "mnt"), FolderSizes.largestFirst(entries, sizes).map { it.name })
  }

  @Test
  fun aFolderWithVolumesIsCountedByItsParts() = runTest {
    val lists =
      mapOf(
        "/var/lib" to listOf(dir("/var/lib/kubelet"), dir("/var/lib/etcd"), file("/var/lib/note", 5), file("/var/lib/link", 9, link = "/usr")),
        "/var/lib/kubelet" to listOf(dir(PODS), dir("/var/lib/kubelet/plugins"), dir("/var/lib/kubelet/pki"), dir("/var/lib/kubelet/gone")),
        PODS to emptyList(),
      )
    val walked = mutableListOf<String>()
    val size =
      FolderSizes.of("/var/lib", list = { lists.getValue(it) }) {
        walked += it
        mapOf("/var/lib/etcd" to 1000L, "/var/lib/kubelet/pki" to 20L)[it]
      }
    assertEquals(1025L, size)
    assertEquals(listOf("/var/lib/kubelet/pki", "/var/lib/kubelet/gone", "/var/lib/etcd"), walked)
  }

  @Test
  fun aMachineIsAskedForOneFolderAndItsOwnTotalIsRead() = runTest {
    val asked = Collections.synchronizedList(mutableListOf<Machine.DiskUsageRequest>())
    fun told(name: String, size: Long = 0, error: String = "") = Machine.DiskUsageInfo.newBuilder().setName(name).setSize(size).setError(error).build()
    val answers =
      mapOf(
        "/var/log" to listOf(told("/var/log/audit/kube/gone.log", error = "no such file or directory"), told("/var/log", 700)),
        "/var/lost" to listOf(told("/var/lost", error = "permission denied")),
      )
    val client = machine { _, request ->
      val asks = Machine.DiskUsageRequest.parseFrom(request)
      asked += asks
      answers.getValue(asks.pathsList.single()).map { it.toByteArray() }
    }
    assertEquals(700L, client.folderSize("10.0.0.1", "/var/log/"))
    assertNull("a folder the machine cannot read", client.folderSize("10.0.0.1", "/var/lost"))
    assertEquals(listOf(1, 1), asked.map { it.recursionDepth })
  }

  @Test
  fun aPodGoneMeanwhileDoesNotEndTheCount() = runTest {
    fun folder(name: String) = Machine.FileInfo.newBuilder().setRelativeName(name).setIsDir(true).build().toByteArray()
    val lists = mapOf(PODS to listOf(folder("."), folder("gone"), folder("kept")), "$PODS/kept" to listOf(folder("."), folder("containers")))
    val client = machine { method, request ->
      if (method == "List") lists[Machine.ListRequest.parseFrom(request).root]
      else Machine.DiskUsageRequest.parseFrom(request).pathsList.map { Machine.DiskUsageInfo.newBuilder().setName(it).setSize(if (it.endsWith("/containers")) 500 else 9000).build().toByteArray() }
    }
    assertEquals(500L, client.folderSize("10.0.0.1", PODS))
    assertNull(client.folderSize("10.0.0.1", "$PODS/gone"))
  }

  /** A machine that answers a method and its request with the messages [answer] gives, and says that the folder is gone when it gives none. */
  private fun machine(answer: (String, ByteArray) -> List<ByteArray>?): TalosClient {
    val channel = Interceptor { chain ->
      val request = chain.request()
      val messages = answer(request.url.pathSegments.last(), Grpc.unframe(Buffer().also { request.body!!.writeTo(it) }.readByteArray()).first())
      val body = Buffer().apply { messages.orEmpty().forEach { write(Grpc.frame(it)) } }
      val said = Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK").body(body.asResponseBody(Grpc.GRPC, body.size))
      if (messages == null) said.header("grpc-status", "2").header("grpc-message", "no such file or directory").build() else said.header("grpc-status", "0").build()
    }
    return TalosClient(Grpc("https://talos.invalid:50000", OkHttpClient.Builder().addInterceptor(channel).build()))
  }

  private companion object {
    const val PODS = "/var/lib/kubelet/pods"
    const val POD = "$PODS/0f3c"
  }
}
