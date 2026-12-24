package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.now.PressureWords
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeDisksTest {

  private val now = Instant.parse("2026-12-24T20:00:00Z")

  private fun disk(percent: Int, inodesUsed: Long? = null, since: Instant? = null) = NodeDisk(100L * GI, (100L - percent) * GI, inodesUsed?.let { 100L }, inodesUsed?.let { 100 - it }, since)

  private fun use(vararg disks: Pair<String, NodeDisks>) = VolumeUse(disks = mapOf(*disks))

  private fun told(use: VolumeUse, vararg core: AttentionItem) = Attention.listed(core.toList(), Attention.disks(use, now)).map { it as AttentionItem.NodePressure }

  private fun words(item: AttentionItem.NodePressure) = PressureWords.lines(item).en()

  @Test
  fun theKubeletTellsItsDisksAndTheOneOfTheImagesOnlyWhenItIsAnother() {
    fun of(node: String) = NodeDisks.of(KubeClient.json.decodeFromString(StatsSummary.serializer(), """{"node":$node,"pods":[]}"""))
    fun read(images: String) = of("""{"nodeName":"n1","fs":{"availableBytes":30,"capacityBytes":100,"usedBytes":60,"inodesFree":900,"inodes":1000},"runtime":{"imageFs":$images}}""")!!
    val shared = read("""{"availableBytes":30,"capacityBytes":100,"usedBytes":20,"inodesFree":900,"inodes":1000}""")
    assertEquals("what root keeps is not available", 70.0, shared.main.percent, 0.01)
    assertNull(shared.images)
    val apart = read("""{"availableBytes":5,"capacityBytes":50,"usedBytes":45}""")
    assertEquals(90.0, apart.images!!.percent, 0.01)
    assertEquals(apart.images, apart.fullest)
    assertNull(of("""{"nodeName":"n1"}"""))
  }

  @Test
  fun aDiskPast85IsToldOnceItStaysThereAndAtOnceFrom90() {
    val first = NodeDisks.since(mapOf("n1" to NodeDisks(disk(86))), emptyMap(), now.minusSeconds(300))
    assertTrue("the kubelet may be removing images", Attention.disks(VolumeUse(disks = first), now.minusSeconds(300)).isEmpty())
    val second = NodeDisks.since(mapOf("n1" to NodeDisks(disk(87))), first, now)
    assertEquals(now.minusSeconds(300), second.getValue("n1").main.fullSince)
    val item = told(VolumeUse(disks = second)).single()
    assertEquals("n1", item.node)
    assertEquals(Severity.WARN, item.severity)
    assertEquals("Disk 87 % full \u00b7 13Gi left", words(item))
    assertEquals(listOf("n2"), told(use("n2" to NodeDisks(disk(90)))).map { it.node })
    val emptied = NodeDisks.since(mapOf("n1" to NodeDisks(disk(70))), second, now)
    assertNull(emptied.getValue("n1").main.fullSince)
    assertTrue(told(VolumeUse(disks = emptied)).isEmpty())
  }

  @Test
  fun inodesRunOutLikeBytes() {
    assertTrue(told(use("n1" to NodeDisks(disk(40, inodesUsed = 89)))).isEmpty())
    assertEquals("Disk 40 % full \u00b7 60Gi left \u00b7 inodes 93 % used", words(told(use("n1" to NodeDisks(disk(40, inodesUsed = 93)))).single()))
  }

  // The disk of the images holds more bytes and has room: the kubelet acts on the inodes of the other one.
  @Test
  fun theDiskThatRunsOutIsToldWhateverTheOtherOneHolds() {
    assertEquals("Disk 40 % full \u00b7 60Gi left \u00b7 inodes 93 % used", words(told(use("n1" to NodeDisks(disk(40, inodesUsed = 93), images = disk(70)))).single()))
    val long = now.minusSeconds(600)
    // 89 % of the inodes is not yet nearly full, 87 % of the bytes is.
    assertEquals("Disk 87 % full \u00b7 13Gi left", words(told(use("n1" to NodeDisks(disk(87, since = long), images = disk(40, inodesUsed = 89)))).single()))
  }

  @Test
  fun aPressureSaysHowFullTheDiskIsAndWhenItIsAboutToEnd() {
    val pressure = AttentionItem.NodePressure("n1", listOf("DiskPressure"), waiting = 2)
    val full = told(use("n1" to NodeDisks(disk(92), pressed = true)), pressure).single()
    assertEquals("Node under DiskPressure\nDisk 92 % full \u00b7 8Gi left\n2 pods wait for it", words(full))
    val back = told(use("n1" to NodeDisks(disk(61), pressed = true)), pressure).single()
    assertTrue(back.disk!!.back)
    assertTrue("Space is back: the kubelet lifts the pressure within 5 min" in words(back).lines())
    assertFalse("the disk of the images is still full", NodeDisks(disk(61), images = disk(95), pressed = true).spaceIsBack)
    assertEquals("Disk of the images 95 % full \u00b7 5Gi left", words(told(use("n1" to NodeDisks(disk(61), images = disk(95)))).single()))
  }

  @Test
  fun aPressureThatEndedLeavesNothingOnceThereIsRoom() {
    assertTrue(told(use("n1" to NodeDisks(disk(61), pressed = true))).isEmpty())
    val memory = AttentionItem.NodePressure("n1", listOf("MemoryPressure"))
    assertEquals(listOf(memory), told(use("n1" to NodeDisks(disk(61))), memory))
  }

  @Test
  fun aMachineHasALineForItsDisk() {
    val room = NodeRoom(mapOf("cpu" to 4.0, "memory" to 8.0 * GI, "pods" to 110.0))
    val lines = NodeResources.lines(room, NodeUsage(1.0, 2.0 * GI), 12, null, NodeDisks(disk(41), images = disk(86)))
    assertEquals(listOf("cpu", "memory", "pods", "disk", "image-disk"), lines.map { it.resource })
    assertEquals("41Gi / 100Gi", lines[3].short.en())
    assertEquals("86 % of 100Gi", NodeResources.words(lines[4], room, null)!!.en())
    assertTrue(lines[3].runsOut)
  }

  private companion object {
    const val GI = 1024L * 1024 * 1024
  }
}
