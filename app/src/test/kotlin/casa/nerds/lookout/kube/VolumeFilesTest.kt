package casa.nerds.lookout.kube

import casa.nerds.lookout.talos.TalosFileGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeFilesTest {
  private val uid = "be8f5656-a958-4634-af7d-eec0a1b2c3d4"

  private fun pod(name: String, claim: String?, phase: String = "Running", node: String? = "worker-1", uid: String = this.uid, deleting: Boolean = false) =
    KubePod(
      PodMeta(name = name, namespace = "media", uid = uid, deletionTimestamp = if (deleting) "2026-12-07T10:00:00Z" else null),
      PodSpec(nodeName = node, volumes = listOfNotNull(Volume("config"), claim?.let { Volume("data", ClaimRef(it)) })),
      PodStatus(phase = phase),
    )

  @Test
  fun onlyRunningPodsOnANodeHoldTheFiles() {
    val pods = listOf(pod("jellyfin-0", "media"), pod("pending", "media", phase = "Pending", node = null), pod("done", "media", phase = "Succeeded"), pod("going", "media", deleting = true), pod("other", "books"), pod("none", null))
    assertEquals(listOf(VolumeUser("jellyfin-0", uid, "worker-1")), VolumeFiles.users("media", pods))
  }

  @Test
  fun aCsiVolumeIsUnderThePodsDirectoryOfTheKubelet() {
    val pv = PersistentVolume(PersistentVolumeSpec(csi = CsiVolume("rook-ceph.rbd.csi.ceph.com")))
    assertEquals("/var/lib/kubelet/pods/$uid/volumes/kubernetes.io~csi/pvc-1/mount", VolumeFiles.path("pvc-1", pv, uid))
  }

  @Test
  fun aHostPathOrLocalVolumeIsADirectoryOfTheNode() {
    assertEquals("/var/local-path-provisioner/pvc-1_media_media", VolumeFiles.path("pvc-1", PersistentVolume(PersistentVolumeSpec(hostPath = VolumeDirectory("/var/local-path-provisioner/pvc-1_media_media"))), uid))
    assertEquals("/var/mnt/disk1", VolumeFiles.path("pvc-1", PersistentVolume(PersistentVolumeSpec(local = VolumeDirectory("/var/mnt/disk1"))), uid))
  }

  @Test
  fun anNfsVolumeIsMountedForThePod() {
    assertEquals("/var/lib/kubelet/pods/$uid/volumes/kubernetes.io~nfs/pvc-1", VolumeFiles.path("pvc-1", PersistentVolume(PersistentVolumeSpec(nfs = VolumeDirectory("/export"))), uid))
  }

  @Test
  fun anUnknownVolumeOpensThePodsVolumes() {
    assertEquals("/var/lib/kubelet/pods/$uid/volumes", VolumeFiles.path("pvc-1", null, uid))
    assertEquals("/var/lib/kubelet/pods/$uid/volumes", VolumeFiles.path("pvc-1", PersistentVolume(), uid))
  }

  @Test
  fun aBlockVolumeHasNoFiles() {
    assertFalse(VolumeFiles.hasFiles(PersistentVolume(PersistentVolumeSpec(volumeMode = "Block", csi = CsiVolume("x")))))
    assertTrue(VolumeFiles.hasFiles(PersistentVolume(PersistentVolumeSpec(volumeMode = "Filesystem"))))
    assertTrue(VolumeFiles.hasFiles(null))
  }

  @Test
  fun theGateLetsTheVolumePathsThrough() {
    listOf(VolumeFiles.path("pvc-1", PersistentVolume(PersistentVolumeSpec(csi = CsiVolume("x"))), uid), VolumeFiles.path("pvc-1", null, uid)).forEach {
      assertNull(TalosFileGate.refusal(it))
      assertNull(TalosFileGate.credentials(it))
    }
  }
}
