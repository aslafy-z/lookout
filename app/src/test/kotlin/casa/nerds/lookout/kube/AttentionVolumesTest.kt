package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionVolumesTest {

  /** A claim of 100 bytes [used] full, [inodes] percent of its inodes when given. */
  private fun fill(name: String, used: Long, inodes: Long? = null, shared: Boolean = false, pods: List<String> = listOf("$name-pod")) =
    ClaimFill("shop", name, used, 100, inodes, inodes?.let { 100L }, "n1", pods.first(), pods, shared)

  private fun items(vararg fills: ClaimFill) = Attention.volumes(VolumeUse(fills.associateBy { "${it.namespace}/${it.claim}" })).map { it as AttentionItem.VolumeFilling }

  @Test
  fun aVolumeNeedsALookFrom85AndAPersonFrom95() {
    val listed = items(fill("a", 84), fill("b", 85), fill("c", 94), fill("d", 95), fill("e", 100))
    assertEquals(listOf("e", "d", "c", "b"), listed.map { it.name })
    assertEquals(listOf(Severity.FAIL, Severity.FAIL, Severity.WARN, Severity.WARN), listed.map { it.severity })
  }

  @Test
  fun aShareIsCutDownSo84Point9IsNotYet85() {
    val nearly = ClaimFill("shop", "a", 849, 1000, null, null, "n1", "p", listOf("p"), shared = false)
    assertTrue(items(nearly).isEmpty())
    val almost = nearly.copy(usedBytes = 949)
    assertEquals(Severity.WARN, items(almost).single().severity)
    assertEquals(94, items(almost).single().percent)
  }

  @Test
  fun inodesRunningOutAreBrokenOnlyFrom95() {
    assertTrue(items(fill("a", 10, inodes = 94)).isEmpty())
    val item = items(fill("a", 10, inodes = 95)).single()
    assertEquals(Severity.FAIL, item.severity)
    assertEquals(95, item.inodePercent)
    assertEquals(10, item.percent)
  }

  @Test
  fun aVolumeOnTheNodesDiskIsTheNodesToTell() {
    assertTrue(items(fill("a", 99, shared = true)).isEmpty())
  }

  @Test
  fun anItemNamesTheClaimItsPodsAndTheFill() {
    val item = items(fill("data-db-0", 96, pods = listOf("db-0", "backup-1"))).single()
    assertEquals(AttentionItem.VolumeFilling("shop", "data-db-0", 96, null, 96, 100, listOf("db-0", "backup-1")), item)
    assertEquals("PersistentVolumeClaim|shop|data-db-0|volume", item.id.key)
    assertEquals(Reason.FULL, item.trouble)
    assertEquals(Reason.FILLING, items(fill("a", 90)).single().trouble)
  }

  @Test
  fun aRefusedReadListsNothing() {
    assertTrue(Attention.volumes(VolumeUse(refused = true)).isEmpty())
  }

  @Test
  fun threeVolumesFillingUpAreOneGroupApartFromTheFullOnes() {
    val listed = items(fill("a", 86), fill("b", 87), fill("c", 88), fill("d", 99))
    val entries = AttentionGroups.entries(Attention.listed(emptyList(), listed))
    assertEquals(2, entries.size)
    val full = entries[0] as AttentionEntry.One
    assertEquals("d", (full.item as AttentionItem.VolumeFilling).name)
    val group = entries[1] as AttentionEntry.Group
    assertEquals(ReasonClass.VOLUME, group.reasonClass)
    assertEquals(Reason.FILLING, group.trouble)
    assertEquals(3, group.items.size)
  }

  @Test
  fun anAlertAboutTheClaimIsToldOnItsItem() {
    val item = items(fill("data-db-0", 96)).single()
    val alert = AttentionItem.Alert("KubePersistentVolumeFillingUp", listOf(AlertInstance("f1", target = Subject("PersistentVolumeClaim", "shop", "data-db-0"))))
    val folded = Attention.foldAlerts(listOf(item, alert))
    assertEquals(listOf<AttentionItem>(item), folded.items)
    assertEquals(mapOf(item.id.key to listOf("KubePersistentVolumeFillingUp")), folded.alerts)
  }
}
