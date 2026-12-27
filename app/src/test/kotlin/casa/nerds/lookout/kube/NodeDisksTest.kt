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

  /** What the kubelet says of a disk of 100 GiB, [percent] of it in use. */
  private fun fs(percent: Double, inodes: Long = 1000) = """{"capacityBytes":${100L * GI},"availableBytes":${((100 - percent) * GI).toLong()},"inodes":$inodes,"inodesFree":${inodes - 100}}"""

  private fun machine(main: String, images: String) =
    NodeDisks.of(KubeClient.json.decodeFromString(StatsSummary.serializer(), """{"node":{"nodeName":"n1","fs":$main,"runtime":{"imageFs":$images}},"pods":[]}"""))!!

  /** The machines told of [disks] on a first read, then on one 5 min later that finds the same. */
  private fun toldOf(disks: NodeDisks): Pair<List<String>, List<String>> {
    val first = NodeDisks.since(mapOf("n1" to disks), emptyMap(), now.minusSeconds(300))
    fun told(read: Map<String, NodeDisks>, at: Instant): List<String> = Attention.listed(Attention.disks(VolumeUse(disks = read), at)).map { words(it as AttentionItem.NodePressure) }
    return told(first, now.minusSeconds(300)) to told(NodeDisks.since(mapOf("n1" to disks), first, now), now)
  }

  // The kubelet measures the room of the images on the one disk of a machine too: pods go from 85 % of it.
  @Test
  fun theDiskThatHoldsTheImagesIsToldBeforePodsArePutOut() {
    fun one(percent: Double) = toldOf(machine(fs(percent), fs(percent)))
    assertEquals(emptyList<String>() to emptyList<String>(), one(79.0))
    assertEquals("the kubelet may be removing images", emptyList<String>() to listOf("Disk 82 % full \u00b7 18Gi left"), one(82.0))
    assertEquals(listOf("Disk 86 % full \u00b7 14Gi left"), one(86.0).first)
    assertEquals(listOf("Disk of the images 86 % full \u00b7 14Gi left"), toldOf(machine(fs(40.0), fs(86.0))).first)
  }

  @Test
  fun aDiskWithoutTheImagesHasFivePercentMore() {
    fun main(percent: Double) = toldOf(machine(fs(percent), fs(40.0)))
    assertEquals(emptyList<String>() to emptyList<String>(), main(83.0))
    assertEquals(emptyList<String>() to listOf("Disk 87 % full \u00b7 13Gi left"), main(87.0))
    assertEquals(listOf("Disk 91 % full \u00b7 9Gi left"), main(91.0).first)
  }

  @Test
  fun twoDisksOfTheSameSizeAreTwo() {
    assertEquals(95.0, machine(fs(40.0), fs(95.0)).images!!.percent, 0.01)
    // One disk read twice while it is written to; XFS counts its inodes from the room that is left.
    assertNull(machine(fs(70.0), fs(70.3, inodes = 1002)).images)
  }

  @Test
  fun theLineOfADiskTurnsAmberWhereNowTellsIt() {
    val room = NodeRoom(mapOf("cpu" to 4.0))
    fun marks(disks: NodeDisks) = NodeResources.lines(room, null, null, null, disks).filter { it.resource != "cpu" }.map { it.warnFrom }
    assertEquals(listOf(0.8), marks(machine(fs(70.0), fs(70.0))))
    assertEquals(listOf(0.85, 0.8), marks(machine(fs(70.0), fs(40.0))))
  }

  @Test
  fun aDiskNearlyFullIsToldOnceItStaysSo() {
    val first = NodeDisks.since(mapOf("n1" to NodeDisks(disk(81))), emptyMap(), now.minusSeconds(300))
    val second = NodeDisks.since(mapOf("n1" to NodeDisks(disk(82))), first, now)
    assertEquals(now.minusSeconds(300), second.getValue("n1").main.fullSince)
    val item = told(VolumeUse(disks = second)).single()
    assertEquals("n1", item.node)
    assertEquals(Severity.WARN, item.severity)
    assertEquals("Disk 82 % full \u00b7 18Gi left", words(item))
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
  fun anotherProblemOfTheMachineIsToldWithItsDisk() {
    val stuck = AttentionItem.NodePressure("n1", emptyList(), problems = listOf("KernelDeadlock"), said = "task umount blocked for more than 300 seconds")
    assertEquals(listOf(stuck), told(VolumeUse(), stuck))
    assertEquals("Disk 92 % full \u00b7 8Gi left\nReports KernelDeadlock\ntask umount blocked for more than 300 seconds", words(told(use("n1" to NodeDisks(disk(92))), stuck).single()))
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
