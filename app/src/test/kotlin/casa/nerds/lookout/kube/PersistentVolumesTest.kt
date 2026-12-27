package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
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
  fun aVolumeKeptWithItsFilesSaysHowAClaimTakesItAgain() {
    fun again(policy: String, phase: String, uid: String = ""","uid":"5d0c"""") =
      page("""{"persistentVolumeReclaimPolicy":"$policy","claimRef":{"namespace":"media","name":"library"$uid},"hostPath":{"path":"/srv/library"}}""", phase).rows.toMap()["To use it again"]
    assertEquals("Remove uid from spec.claimRef in its YAML: a new claim media/library can then take it, with its files", again("Retain", "Released"))
    assertEquals("bound", null, again("Retain", "Bound"))
    assertEquals("its storage goes", null, again("Delete", "Released"))
    assertEquals("kept for that claim already", null, again("Retain", "Available", uid = ""))
  }

  @Test
  fun aVolumeWhoseStorageShouldBeGoneSaysSoWithWhatItsDriverSays() {
    val now = Instant.parse("2026-12-24T12:00:00Z")
    fun page(status: String, warning: String? = null) =
      PersistentVolumes.page(Json.parseToJsonElement("""{"spec":{"persistentVolumeReclaimPolicy":"Delete"},"status":$status}""").jsonObject, now = now, warning = warning)
    val left = page("""{"phase":"Released","lastPhaseTransitionTime":"2026-12-21T12:00:00Z"}""", "VolumeFailedDelete: has snapshots")
    assertEquals("Its claim was deleted 3 d ago, its storage is still there\nVolumeFailedDelete: has snapshots", left.problem?.en())
    assertEquals(PageHealth.WARN, left.health)
    assertEquals(null, page("""{"phase":"Released","lastPhaseTransitionTime":"2026-12-24T11:59:00Z"}""").problem)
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
    val either = only("""{"matchFields":[{"key":"metadata.name","operator":"In","values":["n1","n2"]}]},{"matchExpressions":[{"key":"fast","operator":"Exists"},{"key":"arch","operator":"In","values":["arm64"]}]}""")
    assertEquals("n1, n2 or fast, arch in (arm64)", either["Only from"])
  }

  @Test
  fun aVolumeOfAnotherTypeSaysItsType() {
    assertEquals(listOf("Type" to "iscsi"), page("""{"iscsi":{"targetPortal":"192.0.2.9:3260","iqn":"iqn.2026-01.com.example:disk","lun":0}}""").rows)
  }
}
