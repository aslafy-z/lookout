package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VolumeAttachmentsTest {
  private fun attachment(status: String?, deleting: Boolean = false): JsonObject =
    Json.parseToJsonElement(
        """{"metadata":{"name":"csi-0f"${if (deleting) ""","deletionTimestamp":"2026-12-24T11:00:00Z"""" else ""}},
          "spec":{"attacher":"rbd.csi.example.com","nodeName":"worker-1","source":{"persistentVolumeName":"pv-library"}}${status?.let { ""","status":$it""" }.orEmpty()}}"""
      )
      .jsonObject

  private val held = """{"attached":true,"detachError":{"time":"2026-12-24T11:02:00Z","message":"rpc error: the volume is still mounted"}}"""

  private fun page(obj: JsonObject) = ClusterPages.of("storage.k8s.io", "VolumeAttachment", obj)!!

  @Test
  fun aVolumeOnItsNodeSaysWhichAndWhere() {
    val read = page(attachment("""{"attached":true}"""))
    val page = read.en()
    assertEquals("Attached", page.headline)
    assertNull(page.problem)
    assertNull(read.health)
    assertEquals(listOf("Driver" to "rbd.csi.example.com"), page.rows)
    assertEquals(listOf("volume" to Ref("PersistentVolume", null, "pv-library"), "node" to Ref("Node", null, "worker-1")), page.links)
  }

  @Test
  fun aVolumeTheNodeDoesNotGetSaysWhy() {
    val read = page(attachment("""{"attached":false,"attachError":{"time":"2026-12-24T11:00:00Z","message":"rpc error: too many volumes on the node"}}"""))
    assertEquals("Not attached", read.en().headline)
    assertEquals("rpc error: too many volumes on the node", read.en().problem)
    assertEquals(PageHealth.FAIL, read.health)
  }

  @Test
  fun aVolumeTheNodeDoesNotLetGoSaysWhy() {
    val read = page(attachment(held, deleting = true))
    assertEquals("Not detached", read.en().headline)
    assertEquals("rpc error: the volume is still mounted", read.en().problem)
    assertEquals(PageHealth.FAIL, read.health)
  }

  @Test
  fun aVolumeTheDriverHasNotAnsweredForIsUnderWay() {
    for (status in listOf(null, """{"attached":false}""")) {
      val read = page(attachment(status))
      assertEquals("$status", "Attaching", read.en().headline)
      assertNull("$status", read.en().problem)
      assertEquals("$status", PageHealth.PENDING, read.health)
    }
  }

  @Test
  fun aListTellsTheVolumesThatDoNotMove() {
    assertEquals(InstanceHealth.OK, CustomKinds.instance(attachment("""{"attached":true}""")).health)
    assertNull(CustomKinds.instance(attachment("""{"attached":true}""")).state)
    assertEquals("Attaching", CustomKinds.instance(attachment(null)).state?.en())
    // One that is let go is being deleted, and says so unless the driver fails to.
    assertEquals(InstanceHealth.PENDING, CustomKinds.instance(attachment("""{"attached":true}""", deleting = true)).health)
    val stuck = CustomKinds.instance(attachment(held, deleting = true))
    assertEquals(InstanceHealth.FAIL, stuck.health)
    assertEquals("rpc error: the volume is still mounted", stuck.state?.en())
  }

  @Test
  fun anObjectOfAnotherKindHasNoSuchState() {
    assertNull(VolumeAttachments.state(Json.parseToJsonElement("""{"metadata":{"name":"x"},"spec":{"nodeName":"worker-1"},"status":{"attached":true}}""").jsonObject))
  }
}
