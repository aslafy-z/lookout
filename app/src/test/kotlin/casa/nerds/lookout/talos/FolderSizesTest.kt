package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderSizesTest {
  private fun dir(path: String) = TalosFileEntry(path.substringAfterLast('/'), path, isDir = true, size = 4096, link = null, refused = null)

  private fun file(path: String, size: Long, link: String? = null) = TalosFileEntry(path.substringAfterLast('/'), path, isDir = false, size = size, link = link, refused = null)

  @Test
  fun whatIsOnlyMountedIsNotCounted() {
    assertEquals("the volumes of pods are mounted there", FolderSizes.leftOut("/var/lib/kubelet/pods")!!.en())
    assertEquals("nothing there is on a disk", FolderSizes.leftOut("/proc")!!.en())
    assertNull(FolderSizes.leftOut("/var/lib/kubelet"))
    assertTrue(listOf("/", "/var", "/var/lib", "/var/lib/kubelet").all(FolderSizes::partial))
    assertFalse(FolderSizes.partial("/var/lib/containerd"))
    assertFalse("a name that only starts the same", FolderSizes.partial("/var/li"))
    val entries = listOf(dir("/proc"), dir("/var"), file("/init", 1), TalosFileEntry("dev", "/dev", isDir = true, size = 0, link = null, refused = raw("a device")))
    assertEquals(listOf("/var"), FolderSizes.counted(entries).map { it.path })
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
        "/var/lib/kubelet" to listOf(dir("/var/lib/kubelet/pods"), dir("/var/lib/kubelet/plugins"), dir("/var/lib/kubelet/pki"), dir("/var/lib/kubelet/gone")),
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
    val channel = Interceptor { chain ->
      val request = chain.request()
      val asks = Machine.DiskUsageRequest.parseFrom(Grpc.unframe(Buffer().also { request.body!!.writeTo(it) }.readByteArray()).first())
      asked += asks
      val body = Buffer().apply { answers.getValue(asks.pathsList.single()).forEach { write(Grpc.frame(it.toByteArray())) } }
      Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK").header("grpc-status", "0").body(body.asResponseBody(Grpc.GRPC, body.size)).build()
    }
    val client = TalosClient(Grpc("https://talos.invalid:50000", OkHttpClient.Builder().addInterceptor(channel).build()))
    assertEquals(700L, client.folderSize("10.0.0.1", "/var/log/"))
    assertNull("a folder the machine cannot read", client.folderSize("10.0.0.1", "/var/lost"))
    assertEquals(listOf(1, 1), asked.map { it.recursionDepth })
  }
}
