package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CephPoolsTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val replicated =
    json(
      """{"metadata":{"namespace":"rook-ceph","name":"safe-fast"},
      "spec":{"failureDomain":"host","deviceClass":"ssd","replicated":{"size":3},"parameters":{"compression_mode":"aggressive","target_size_ratio":"0.5"},
        "quotas":{"maxSize":"500Gi","maxObjects":1000000},"mirroring":{"enabled":true,"mode":"image"}},
      "status":{"phase":"Ready","conditions":[{"type":"Ready","status":"True","reason":"ReconcileSucceeded","message":"Reconcile succeeded"}]}}"""
    )

  private val erasure =
    json(
      """{"metadata":{"namespace":"rook-ceph","name":"cold"},
      "spec":{"failureDomain":"zone","erasureCoded":{"dataChunks":4,"codingChunks":2},"replicated":{"size":0},"quotas":{"maxBytes":10737418240}},
      "status":{"phase":"Failure","conditions":[
        {"type":"Progressing","status":"False","reason":"ReconcileStarted","message":"Reconcile started"},
        {"type":"Failure","status":"True","reason":"ReconcileFailed","message":"failed to create pool: erasure code profile needs 6 OSDs in 6 zones"}]}}"""
    )

  private val filesystem =
    json(
      """{"metadata":{"namespace":"rook-ceph","name":"shared"},
      "spec":{"metadataPool":{"replicated":{"size":3},"failureDomain":"host"},
        "dataPools":[{"name":"replicated","replicated":{"size":3},"failureDomain":"host"},{"name":"ec","erasureCoded":{"dataChunks":2,"codingChunks":1}}],
        "metadataServer":{"activeCount":1,"activeStandby":true}},
      "status":{"phase":"Ready"}}"""
    )

  private val objectStore =
    json(
      """{"metadata":{"namespace":"rook-ceph","name":"objects"},
      "spec":{"metadataPool":{"replicated":{"size":3}},"dataPool":{"erasureCoded":{"dataChunks":2,"codingChunks":1},"failureDomain":"host"},"gateway":{"instances":2,"port":80,"securePort":443}},
      "status":{"phase":"Progressing","message":"waiting for the gateway deployment","endpoints":{"insecure":["http://rook-ceph-rgw-objects.rook-ceph.svc:80"],"secure":["https://rook-ceph-rgw-objects.rook-ceph.svc:443"]}}}"""
    )

  private fun KindPage.rowsEn() = rows.map { it.first.en() to it.second.en() }

  @Test
  fun aReplicatedBlockPool() {
    val row = CephPools.row(CephPoolKind.BLOCK, replicated)
    assertEquals("3 replicas · host · ssd", row.summary?.en())
    assertFalse(row.troubled)
    val page = CephPools.page(CephPoolKind.BLOCK, replicated)
    assertEquals("Ready", page.headline?.en())
    assertNull(page.problem)
    assertEquals(
      listOf(
        "Replication" to "3 replicas",
        "Failure domain" to "host",
        "Device class" to "ssd",
        "Quota" to "500Gi · 1000000 objects",
        "Compression" to "aggressive",
        "Mirroring" to "image",
        "Parameters" to "target_size_ratio=0.5",
      ),
      page.rowsEn(),
    )
  }

  @Test
  fun anErasureCodedPoolThatFailsSaysWhy() {
    assertEquals("Erasure coding 4+2 · zone", CephPools.row(CephPoolKind.BLOCK, erasure).summary?.en())
    val page = CephPools.page(CephPoolKind.BLOCK, erasure)
    assertEquals("Failure", page.headline?.en())
    assertEquals("ReconcileFailed: failed to create pool: erasure code profile needs 6 OSDs in 6 zones", page.problem?.en())
    assertEquals(listOf("Replication" to "Erasure coding 4+2", "Failure domain" to "zone", "Quota" to "10.0 GiB"), page.rowsEn())
  }

  @Test
  fun aSingleReplica() {
    assertEquals("1 replica", CephPools.replication(json("""{"replicated":{"size":1}}"""))?.en())
    assertNull(CephPools.replication(json("""{}""")))
  }

  @Test
  fun aFilesystem() {
    assertEquals("2 data pools · 1 active metadata server", CephPools.row(CephPoolKind.FILESYSTEM, filesystem).summary?.en())
    assertEquals(
      listOf(
        "Metadata pool" to "3 replicas · host",
        "Data pool replicated" to "3 replicas · host",
        "Data pool ec" to "Erasure coding 2+1",
        "Metadata servers" to "1 active metadata server · with a hot standby each",
      ),
      CephPools.page(CephPoolKind.FILESYSTEM, filesystem).rowsEn(),
    )
  }

  @Test
  fun anObjectStoreStillSettingUp() {
    val row = CephPools.row(CephPoolKind.OBJECT_STORE, objectStore)
    assertEquals("Erasure coding 2+1 · host · 2 gateways", row.summary?.en())
    assertTrue(row.troubled)
    val page = CephPools.page(CephPoolKind.OBJECT_STORE, objectStore)
    assertEquals("waiting for the gateway deployment", page.problem?.en())
    assertEquals(
      listOf(
        "Metadata pool" to "3 replicas",
        "Data pool" to "Erasure coding 2+1 · host",
        "Gateway" to "2 gateways · port 80 · secure port 443",
        "Endpoints" to "http://rook-ceph-rgw-objects.rook-ceph.svc:80\nhttps://rook-ceph-rgw-objects.rook-ceph.svc:443",
      ),
      page.rowsEn(),
    )
  }

  @Test
  fun anObjectWithoutStatusIsNotTroubled() {
    val bare = json("""{"metadata":{"namespace":"rook-ceph","name":"new"},"spec":{"replicated":{"size":2}}}""")
    assertFalse(CephPools.row(CephPoolKind.BLOCK, bare).troubled)
    assertNull(CephPools.page(CephPoolKind.BLOCK, bare).problem)
    assertNull("no phase: the object page words its state as for any kind", CephPools.page(CephPoolKind.BLOCK, bare).headline)
  }

  @Test
  fun rowsKeepOneClusterAndPutTroubleFirst() {
    val list =
      json(
        """{"items":[
        {"metadata":{"namespace":"rook-ceph","name":"b"},"status":{"phase":"Ready"}},
        {"metadata":{"namespace":"rook-ceph","name":"c"},"status":{"phase":"Failure"}},
        {"metadata":{"namespace":"ceph-lab","name":"other"},"status":{"phase":"Ready"}},
        {"metadata":{"namespace":"rook-ceph","name":"a"},"status":{"phase":"Ready"}}]}"""
      )
    assertEquals(listOf("c", "a", "b"), CephPools.rows(CephPoolKind.BLOCK, list, "rook-ceph").map { it.name })
  }

  @Test
  fun theCephPoolsOfEachKind() {
    val block = CephPools.row(CephPoolKind.BLOCK, replicated)
    assertTrue(CephPools.holds(block, "safe-fast"))
    assertFalse(CephPools.holds(block, "safe-fast-2"))
    val builtIn = CephPools.row(CephPoolKind.BLOCK, json("""{"metadata":{"namespace":"rook-ceph","name":"builtin-mgr"},"spec":{"name":".mgr","replicated":{"size":3}}}"""))
    assertTrue(CephPools.holds(builtIn, ".mgr"))
    assertFalse(CephPools.holds(builtIn, "builtin-mgr"))
    val fs = CephPools.row(CephPoolKind.FILESYSTEM, filesystem)
    assertEquals(listOf("shared-metadata", "shared-replicated"), listOf("shared-metadata", "shared-replicated", "shared2-metadata", "safe-fast").filter { CephPools.holds(fs, it) })
    val store = CephPools.row(CephPoolKind.OBJECT_STORE, objectStore)
    assertEquals(listOf("objects.rgw.buckets.data", "objects.rgw.meta"), listOf("objects.rgw.buckets.data", "objects.rgw.meta", ".rgw.root", "objects-metadata").filter { CephPools.holds(store, it) })
  }

  @Test
  fun aBuiltInPoolNamesItsCephPool() {
    val page = CephPools.page(CephPoolKind.BLOCK, json("""{"metadata":{"namespace":"rook-ceph","name":"builtin-mgr"},"spec":{"name":".mgr","replicated":{"size":3}}}"""))
    assertEquals(listOf("Replication" to "3 replicas", "Ceph pool" to ".mgr"), page.rowsEn())
  }

  private fun storageClass(name: String, provisioner: String, parameters: String) = json("""{"metadata":{"name":"$name"},"provisioner":"$provisioner","parameters":{$parameters}}""")

  @Test
  fun theStorageClassesThatProvisionFromIt() {
    val classes =
      listOf(
        storageClass("fast", "rook-ceph.rbd.csi.ceph.com", """"clusterID":"rook-ceph","pool":"safe-fast""""),
        storageClass("cold-ec", "rook-ceph.rbd.csi.ceph.com", """"clusterID":"rook-ceph","pool":"safe-fast","dataPool":"cold""""),
        storageClass("lab-fast", "ceph-lab.rbd.csi.ceph.com", """"clusterID":"ceph-lab","pool":"safe-fast""""),
        storageClass("shared", "rook-ceph.cephfs.csi.ceph.com", """"clusterID":"rook-ceph","fsName":"shared","pool":"shared-replicated""""),
        storageClass("buckets", "rook-ceph.ceph.rook.io/bucket", """"objectStoreName":"objects","objectStoreNamespace":"rook-ceph""""),
        storageClass("local", "rancher.io/local-path", ""),
      )
    assertEquals(listOf("cold-ec", "fast"), CephPools.storageClasses(CephPoolKind.BLOCK, replicated, classes))
    assertEquals(listOf("cold-ec"), CephPools.storageClasses(CephPoolKind.BLOCK, erasure, classes))
    assertEquals(listOf("shared"), CephPools.storageClasses(CephPoolKind.FILESYSTEM, filesystem, classes))
    assertEquals(listOf("buckets"), CephPools.storageClasses(CephPoolKind.OBJECT_STORE, objectStore, classes))
    assertEquals(emptyList<String>(), CephPools.storageClasses(CephPoolKind.FILESYSTEM, replicated, classes))
  }

  @Test
  fun kindsByTheirKubernetesName() {
    assertEquals(CephPoolKind.FILESYSTEM, CephPoolKind.of("CephFilesystem"))
    assertNull(CephPoolKind.of("CephCluster"))
  }
}
