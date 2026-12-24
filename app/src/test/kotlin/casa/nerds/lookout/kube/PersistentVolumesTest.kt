package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PersistentVolumesTest {
  private fun page(spec: String, phase: String = "Bound"): KindPageEn =
    ClusterPages.of("", "PersistentVolume", Json.parseToJsonElement("""{"metadata":{"name":"pv-1"},"spec":$spec,"status":{"phase":"$phase"}}""").jsonObject)!!.en()

  @Test
  fun aBoundVolumeSaysItsSizeItsClaimAndWhatBecomesOfIt() {
    val page =
      page(
        """{"capacity":{"storage":"20Gi"},"accessModes":["ReadWriteOnce"],"volumeMode":"Filesystem","persistentVolumeReclaimPolicy":"Delete","storageClassName":"fast",
          "claimRef":{"kind":"PersistentVolumeClaim","namespace":"media","name":"library"},"csi":{"driver":"rbd.csi.example.com","volumeHandle":"0001-0009"}}"""
      )
    assertEquals(listOf(StatEn("20Gi", "capacity")), page.stats)
    assertEquals(
      listOf(
        "Reclaim policy" to "Delete: its files go with the claim",
        "Access" to "ReadWriteOnce",
        "Volume mode" to "Filesystem",
        "Driver" to "rbd.csi.example.com",
        "Volume handle" to "0001-0009",
      ),
      page.rows,
    )
    assertEquals(
      listOf("pvc" to Ref("PersistentVolumeClaim", "media", "library"), "class" to Ref("StorageClass", null, "fast", "storage.k8s.io")),
      page.links,
    )
  }

  @Test
  fun aReleasedVolumeSaysThatItsClaimIsDeletedAndLinksNoClaim() {
    val page = page("""{"persistentVolumeReclaimPolicy":"Retain","claimRef":{"namespace":"media","name":"library"},"nfs":{"server":"192.0.2.7","path":"/export/library"}}""", "Released")
    assertEquals(
      listOf("Claim" to "media/library, deleted", "Reclaim policy" to "Retain: its files stay when the claim is deleted", "Server" to "192.0.2.7", "Path" to "/export/library"),
      page.rows,
    )
    assertEquals(emptyList<Pair<String, Ref>>(), page.links)
  }

  @Test
  fun aVolumeKeptForAClaimSaysForWhich() {
    val spec = """{"persistentVolumeReclaimPolicy":"Retain","claimRef":{"namespace":"media","name":"library"},"hostPath":{"path":"/srv/library"}}"""
    assertEquals("Claim" to "kept for media/library", page(spec, "Available").rows.firstOrNull())
    assertEquals(null, page("""{"hostPath":{"path":"/srv/library"}}""", "Available").rows.firstOrNull { it.first == "Claim" })
  }

  @Test
  fun aVolumeOfSomeNodesSaysWhich() {
    fun only(terms: String) = page("""{"local":{"path":"/mnt/disk1"},"nodeAffinity":{"required":{"nodeSelectorTerms":[$terms]}}}""").rows.toMap()
    val host = only("""{"matchExpressions":[{"key":"kubernetes.io/hostname","operator":"In","values":["worker-2"]}]}""")
    assertEquals("worker-2", host["Only from"])
    assertEquals("/mnt/disk1", host["Path"])
    val zone = only("""{"matchExpressions":[{"key":"topology.kubernetes.io/zone","operator":"In","values":["eu-west-3a"]}]}""")
    assertEquals("topology.kubernetes.io/zone in (eu-west-3a)", zone["Only from"])
  }

  @Test
  fun aVolumeOfAnotherTypeSaysItsType() {
    assertEquals(listOf("Type" to "iscsi"), page("""{"iscsi":{"targetPortal":"192.0.2.9:3260","iqn":"iqn.2026-01.com.example:disk","lun":0}}""").rows)
  }
}
