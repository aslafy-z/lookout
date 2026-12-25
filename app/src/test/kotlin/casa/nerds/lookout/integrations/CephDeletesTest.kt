package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CephDeletesTest {
  private val server = FakeServer()

  private suspend fun read(kind: String, spec: String, annotations: String = "", group: String = Ceph.GROUP): ModuleDelete? {
    server.enqueue(MockResponse(body = """{"apiVersion":"$group/v1","kind":"$kind","metadata":{"name":"main","annotations":{$annotations}},"spec":{$spec}}"""))
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    return IntegrationModules.deleted(kube, kind, Ceph.GROUP, "u1", "/apis/ceph.rook.io/v1/namespaces/rook-ceph/${kind.lowercase()}s/main")
  }

  /** Checks that [said] is told in gray, and that the name is not asked for. */
  private fun keeps(said: String, module: ModuleDelete?) = assertEquals(listOf(null, said, false), listOf(module?.warning?.en(), module?.note?.en(), module?.typed))

  /** Checks that [said] is told in red, and that the name is asked for. */
  private fun loses(said: String, module: ModuleDelete?) = assertEquals(listOf(said, null, true), listOf(module?.warning?.en(), module?.note?.en(), module?.typed))

  @Test
  fun aFilesystemTakesTheFilesNoVolumeHolds() = runTest {
    val pools = """"dataPools":[{"replicated":{"size":3}}]"""
    loses("Rook waits until the filesystem holds no volume, then deletes it with every other file on it.", read("CephFilesystem", pools))
    keeps("The filesystem stays in Ceph with its files: its preserveFilesystemOnDelete is on.", read("CephFilesystem", """$pools,"preserveFilesystemOnDelete":true"""))
    keeps("Its pools stay in Ceph: its preservePoolsOnDelete is on.", read("CephFilesystem", """$pools,"preservePoolsOnDelete":true"""))
    keeps("The filesystem stays in Ceph: Rook did not make it.", read("CephFilesystem", """"metadataServer":{"activeCount":1}"""))
  }

  @Test
  fun aPoolWaitsForItsImagesUnlessItIsForced() = runTest {
    keeps("Rook waits until no image is left in the pool, then deletes it in Ceph.", read("CephBlockPool", ""))
    keeps("Rook waits until no image is left in the pool, then deletes it in Ceph.", read("CephBlockPool", "", """"rook.io/force-deletion":"false""""))
    loses(
      "Rook deletes every image in the pool with it, and their snapshots, those in use too: it has the annotation rook.io/force-deletion.",
      read("CephBlockPool", "", """"rook.io/force-deletion":"True""""),
    )
  }

  @Test
  fun anObjectStoreMayTakeItsBuckets() = runTest {
    loses(
      "Rook waits until the store holds no bucket and no user, then deletes its pools in Ceph. It does not wait when it cannot get its own access to the store: all the store holds is then lost.",
      read("CephObjectStore", """"zone":{"name":""}"""),
    )
    keeps("Its pools stay in Ceph: its preservePoolsOnDelete is on.", read("CephObjectStore", """"preservePoolsOnDelete":true"""))
    keeps("Its pools stay in Ceph: they are those of the zone east.", read("CephObjectStore", """"zone":{"name":"east"}"""))
    keeps("It runs outside of this cluster: Rook leaves it as it is.", read("CephObjectStore", """"gateway":{"externalRgwEndpoints":[{"ip":"192.0.2.7"}]}"""))
  }

  @Test
  fun aClusterWipesItsDisksOnceThatIsConfirmed() = runTest {
    val wipe = """"cleanupPolicy":{"confirmation":"yes-really-destroy-data"}"""
    keeps("Rook waits until no pool and no volume is left, then stops Ceph. What is on the disks stays there.", read("CephCluster", """"cleanupPolicy":{"confirmation":""}"""))
    loses("Rook waits until no pool and no volume is left, then wipes the disks of this cluster on every machine: its cleanupPolicy confirms it.", read("CephCluster", wipe))
    keeps("It runs outside of this cluster: Rook leaves it as it is.", read("CephCluster", """$wipe,"external":{"enable":true}"""))
  }

  @Test
  fun aClusterMayNotWaitForItsVolumes() = runTest {
    loses(
      "Rook waits until no pool is left, but not for the volumes: its allowUninstallWithVolumes is on. It then stops Ceph. What is on the disks stays there.",
      read("CephCluster", """"cleanupPolicy":{"allowUninstallWithVolumes":true}"""),
    )
    loses(
      "Rook waits until no pool is left, but not for the volumes: its allowUninstallWithVolumes is on. It then wipes the disks of this cluster on every machine: its cleanupPolicy confirms it.",
      read("CephCluster", """"cleanupPolicy":{"allowUninstallWithVolumes":true,"confirmation":"yes-really-destroy-data"}"""),
    )
  }

  @Test
  fun theNameIsTypedUntilTheObjectIsRead() = runTest {
    for (kind in listOf("CephCluster", "CephBlockPool", "CephFilesystem", "CephObjectStore")) {
      assertTrue(kind, IntegrationModules.deletes(kind, Ceph.GROUP)?.typed == true)
      assertNull(kind, IntegrationModules.deletes(kind, "example.com"))
    }
    assertNull("another group has a kind of that name", read("CephCluster", "", group = "example.com"))
  }
}
