package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VolumeSnapshotsTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun snapshot(status: String?, source: String = """{"persistentVolumeClaimName":"library"}"""): JsonObject =
    json("""{"metadata":{"name":"before-upgrade","namespace":"media"},"spec":{"volumeSnapshotClassName":"fast","source":$source}${status?.let { ""","status":$it""" }.orEmpty()}}""")

  private val ready = """{"readyToUse":true,"restoreSize":"20Gi","creationTime":"2026-12-24T09:00:00Z","boundVolumeSnapshotContentName":"snapcontent-1"}"""

  private val refused = """{"readyToUse":false,"error":{"time":"2026-12-24T11:00:00Z","message":"rpc error: the pool is full"}}"""

  @Test
  fun aSnapshotThatCanBeUsedSaysItsSizeAndWhenItWasTaken() {
    val read = VolumeSnapshots.snapshot(snapshot(ready), now)
    val page = read.en()
    assertEquals("Ready", page.headline)
    assertNull(page.problem)
    assertNull(read.health)
    assertEquals(listOf(StatEn("20Gi", "size")), page.stats)
    assertEquals(listOf("Taken" to "3 h ago"), page.rows)
    assertEquals(
      listOf(
        "claim" to Ref("PersistentVolumeClaim", "media", "library"),
        "content" to Ref("VolumeSnapshotContent", null, "snapcontent-1", "snapshot.storage.k8s.io"),
        "class" to Ref("VolumeSnapshotClass", null, "fast", "snapshot.storage.k8s.io"),
      ),
      page.links,
    )
  }

  @Test
  fun aSnapshotItsDriverRefusesSaysWhy() {
    val read = VolumeSnapshots.snapshot(snapshot(refused), now)
    val page = read.en()
    assertEquals("Not ready", page.headline)
    assertEquals("rpc error: the pool is full", page.problem)
    assertEquals(PageHealth.FAIL, read.health)
  }

  @Test
  fun aSnapshotBeingTakenIsUnderWay() {
    val read = VolumeSnapshots.snapshot(snapshot("""{"readyToUse":false}"""), now)
    val page = read.en()
    assertEquals("Not ready", page.headline)
    assertNull(page.problem)
    assertEquals(PageHealth.PENDING, read.health)
  }

  @Test
  fun aSnapshotNothingHasLookedAtSaysSo() {
    assertEquals("No status", VolumeSnapshots.snapshot(snapshot(null), now).en().headline)
  }

  @Test
  fun aSnapshotMadeFromAContentNamesItBeforeItIsBound() {
    val page = VolumeSnapshots.snapshot(snapshot(null, source = """{"volumeSnapshotContentName":"imported"}"""), now).en()
    assertEquals(listOf("content" to Ref("VolumeSnapshotContent", null, "imported", "snapshot.storage.k8s.io"), "class" to Ref("VolumeSnapshotClass", null, "fast", "snapshot.storage.k8s.io")), page.links)
  }

  @Test
  fun aContentSaysWhereItIsAndWhatBecomesOfIt() {
    fun content(policy: String) =
      VolumeSnapshots.content(
          json(
            """{"metadata":{"name":"snapcontent-1"},"spec":{"driver":"rbd.csi.example.com","deletionPolicy":"$policy","volumeSnapshotClassName":"fast",
              "volumeSnapshotRef":{"kind":"VolumeSnapshot","namespace":"media","name":"before-upgrade"}},
              "status":{"readyToUse":true,"restoreSize":21474836480,"snapshotHandle":"0001-0009"}}"""
          )
        )
        .en()
    val page = content("Delete")
    assertEquals("Ready", page.headline)
    assertEquals(listOf(StatEn("20.0 GiB", "size")), page.stats)
    assertEquals(listOf("Deletion policy" to "Delete: its data goes with the VolumeSnapshot", "Driver" to "rbd.csi.example.com", "Snapshot handle" to "0001-0009"), page.rows)
    assertEquals(
      listOf("snapshot" to Ref("VolumeSnapshot", "media", "before-upgrade", "snapshot.storage.k8s.io"), "class" to Ref("VolumeSnapshotClass", null, "fast", "snapshot.storage.k8s.io")),
      page.links,
    )
    assertEquals("Deletion policy" to "Retain: its data stays when the VolumeSnapshot is deleted", content("Retain").rows.firstOrNull())
  }

  @Test
  fun bothKindsHaveTheirPage() {
    assertNotNull(ClusterPages.of(VolumeSnapshots.GROUP, "VolumeSnapshot", snapshot(ready)))
    assertNotNull(ClusterPages.of(VolumeSnapshots.GROUP, "VolumeSnapshotContent", snapshot(ready)))
    assertNull("a kind of another group", ClusterPages.of("example.com", "VolumeSnapshot", snapshot(ready)))
  }

  @Test
  fun aListOfSnapshotsTellsTheOnesThatFailed() {
    assertEquals(InstanceHealth.OK, CustomKinds.instance(snapshot(ready)).health)
    assertNull(CustomKinds.instance(snapshot(ready)).state)
    val failed = CustomKinds.instance(snapshot(refused))
    assertEquals(InstanceHealth.FAIL, failed.health)
    assertEquals("rpc error: the pool is full", failed.state?.en())
    assertEquals(InstanceHealth.PENDING, CustomKinds.instance(snapshot("""{"readyToUse":false}""")).health)
    assertNull(CustomKinds.instance(snapshot(null)).health)
  }
}
