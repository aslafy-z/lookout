package casa.nerds.lookout.demo

import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.talos.TalosMachine
import dev.talos.api.machine.Machine
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The figures a demo machine reads from the Docker host become its own share. */
class DemoHostFiguresTest {

  private val hostKib = 63_574_064L
  private val hostDisk = 982_277_472_256L
  private val host = HostFacts(cpus = 16, memoryKib = hostKib, diskBytes = setOf(hostDisk), kernel = "6.18.63-3-lts")
  private val node = NodeShare(cores = 4, memoryKib = 8L * 1024 * 1024, memoryUsedKib = 934_160, diskBytes = 254_986_772_480)

  private fun disk(filesystem: String, on: String) = Machine.MountStat.newBuilder().setFilesystem(filesystem).setMountedOn(on).setSize(hostDisk).setAvailable(60_900_118_528)

  private fun cpu(user: Double) = Machine.CPUStat.newBuilder().setUser(user).setIdle(100.0).build()

  private val captured =
    mapOf(
      "machine.MachineService/LoadAvg" to Machine.LoadAvgResponse.newBuilder().addMessages(Machine.LoadAvg.newBuilder().setLoad1(37.53).setLoad5(32.42).setLoad15(24.73)).build().toByteArray(),
      "machine.MachineService/SystemStat" to
        Machine.SystemStatResponse.newBuilder().addMessages(Machine.SystemStat.newBuilder().setBootTime(1_796_486_010).setCpuTotal(cpu(160.0)).addAllCpu((1..16).map { cpu(it.toDouble()) })).build().toByteArray(),
      "machine.MachineService/Memory" to
        Machine.MemoryResponse.newBuilder().addMessages(Machine.Memory.newBuilder().setMeminfo(Machine.MemInfo.newBuilder().setMemtotal(hostKib).setMemavailable(10_981_812).setSwaptotal(4_194_300))).build().toByteArray(),
      "machine.MachineService/Mounts" to
        Machine.MountsResponse.newBuilder()
          .addMessages(
            Machine.Mounts.newBuilder()
              .addStats(Machine.MountStat.newBuilder().setFilesystem("tmpfs").setMountedOn("/etc/cni").setSize(hostKib * 512).setAvailable(hostKib * 512 - 4096))
              .addStats(Machine.MountStat.newBuilder().setFilesystem("shm").setMountedOn("/dev/shm").setSize(67_108_864).setAvailable(67_108_864))
              .addStats(disk("overlay", "/"))
              .addStats(disk("/dev/mapper/root", "/system/state"))
              .addStats(disk("/dev/mapper/root", "/var"))
          )
          .build()
          .toByteArray(),
      "machine.MachineService/Hostname" to byteArrayOf(1, 2, 3),
    )

  private fun stats(answers: Map<String, ByteArray>) =
    TalosMachine.stats(
      Machine.LoadAvgResponse.parseFrom(answers["machine.MachineService/LoadAvg"]).getMessages(0),
      Machine.SystemStatResponse.parseFrom(answers["machine.MachineService/SystemStat"]).getMessages(0),
      Machine.MemoryResponse.parseFrom(answers["machine.MachineService/Memory"]).getMessages(0).meminfo,
    )

  @Test
  fun aQuietMachineCountsItsOwnCoresAndAQuietLoad() {
    val s = stats(DemoHostFigures.machine("cp-2", captured, node))
    assertEquals(4, s.cores)
    for (load in listOf(s.load1, s.load5, s.load15)) assertTrue("$load", load in 0.4..1.6)
    assertEquals(LoadLevel.OK, s.loadLevel)
  }

  @Test
  fun theLoadIsTheSameAtEveryRunAndDiffersByMachine() {
    assertEquals(DemoHostFigures.load("cp-2", 4), DemoHostFigures.load("cp-2", 4))
    // Names one letter apart, as the demo's are: each still gets a load of its own, the 1 minute one too.
    for (names in listOf(listOf("cp-1", "cp-2", "cp-3"), listOf("worker-2", "worker-3"))) assertEquals(names.size, names.map { DemoHostFigures.load(it, 4).first }.toSet().size)
  }

  @Test
  fun oneWorkerIsOverItsCpus() {
    val s = stats(DemoHostFigures.machine(DemoHostFigures.LOOK, captured, node.copy(cores = 8)))
    assertTrue(DemoHostFigures.LOOK.startsWith("worker-"))
    assertEquals(8, s.cores)
    assertEquals(LoadLevel.HIGH, s.loadLevel)
  }

  @Test
  fun theCpuTotalIsTheSumOfTheCoresKept() {
    val stat = Machine.SystemStatResponse.parseFrom(DemoHostFigures.machine("cp-1", captured, node)["machine.MachineService/SystemStat"]).getMessages(0)
    assertEquals(listOf(1.0, 2.0, 3.0, 4.0), stat.cpuList.map { it.user })
    assertEquals(10.0, stat.cpuTotal.user, 0.0)
    assertEquals(400.0, stat.cpuTotal.idle, 0.0)
    assertEquals(1_796_486_010L, stat.bootTime)
  }

  @Test
  fun theMemoryIsTheNodesWithWhatItsPodsUse() {
    val answers = DemoHostFigures.machine("cp-1", captured, node)
    val s = stats(answers)
    assertEquals(8L * 1024 * 1024 * 1024, s.memoryTotal)
    assertEquals(934_160L * 1024, s.memoryUsed)
    assertEquals(0L, Machine.MemoryResponse.parseFrom(answers["machine.MachineService/Memory"]).getMessages(0).meminfo.swaptotal)
  }

  @Test
  fun aTmpfsOfHalfTheHostsMemoryBecomesHalfTheMachines() {
    val stats = Machine.MountsResponse.parseFrom(DemoHostFigures.machine("cp-1", captured, node)["machine.MachineService/Mounts"]).getMessages(0).statsList
    assertEquals(node.memoryKib * 512, stats[0].size)
    assertEquals(node.memoryKib * 512 - 4096, stats[0].available)
    assertEquals(67_108_864L, stats[1].size)
  }

  @Test
  fun theHostsDiskBecomesTheMachinesOwn() {
    val stats = Machine.MountsResponse.parseFrom(DemoHostFigures.machine("cp-1", captured, node)["machine.MachineService/Mounts"]).getMessages(0).statsList.drop(2)
    assertEquals(listOf("overlay", DemoHostFigures.EPHEMERAL, DemoHostFigures.EPHEMERAL), stats.map { it.filesystem })
    for (s in stats) {
      assertEquals(node.diskBytes, s.size)
      assertTrue("${s.available}", s.available.toDouble() / s.size in DemoHostFigures.FREE_LOW..DemoHostFigures.FREE_HIGH)
    }
    // Every mount of the disk tells the same, so the Mounts tab tells the disk once.
    assertEquals(1, stats.map { it.size to it.available }.toSet().size)
  }

  @Test
  fun aLeakOfTheHostIsFoundAndTheRewriteLeavesNone() {
    fun encoded(answers: Map<String, ByteArray>, call: String) = Base64.getEncoder().encodeToString(answers[call])
    fun dataSet(answers: Map<String, ByteArray>) =
      Json.parseToJsonElement(
          """{"nodes":{"10.7.0.11":{"hostname":"cp-1","unary":{${listOf("SystemStat", "Memory", "Mounts").joinToString(",") { "\"machine.MachineService/$it\":{\"message\":\"${encoded(answers, "machine.MachineService/$it")}\"}" }}}}}}"""
        )
        .jsonObject
    val leaks = DemoHostFigures.leaks(dataSet(captured), mapOf("cp-1" to node), host)
    assertEquals(leaks.toString(), 4, leaks.size)
    assertEquals(emptyList<String>(), DemoHostFigures.leaks(dataSet(DemoHostFigures.machine("cp-1", captured, node)), mapOf("cp-1" to node), host))
    assertEquals(1, DemoHostFigures.leaks(Json.parseToJsonElement("""{"nodes":{},"note":"${host.kernel}"}""").jsonObject, emptyMap(), host).size)
  }

  @Test
  fun otherAnswersPassAsTheyAre() {
    assertArrayEquals(byteArrayOf(1, 2, 3), DemoHostFigures.machine("cp-1", captured, node)["machine.MachineService/Hostname"])
  }

  @Test
  fun theDataSetLeavesOutTheHostsStatsAndRewritesTheSameTwice() {
    fun encoded(call: String) = Base64.getEncoder().encodeToString(captured[call])
    val recorded =
      Json.parseToJsonElement(
          """{"capturedAt":"2026-12-07T16:43:26Z","nodes":{"10.7.0.11":{"hostname":"cp-1","unary":{
            "machine.MachineService/LoadAvg":{"message":"${encoded("machine.MachineService/LoadAvg")}"},
            "machine.MachineService/Memory":{"message":"${encoded("machine.MachineService/Memory")}"},
            "machine.MachineService/EtcdStatus":{"status":12,"message":"not a control plane"}},
            "cosi":{"perf|CPUStats.perf.talos.dev":[],"perf|MemoryStats.perf.talos.dev":[],"runtime|MachineStatuses.runtime.talos.dev":["AA=="]}}}}"""
        )
        .jsonObject
    val once = DemoHostFigures.rewrite(recorded, mapOf("cp-1" to node))
    val machine = once["nodes"]!!.jsonObject["10.7.0.11"]!!.jsonObject
    assertEquals(setOf("runtime|MachineStatuses.runtime.talos.dev"), machine["cosi"]!!.jsonObject.keys)
    assertEquals(recorded["nodes"]!!.jsonObject["10.7.0.11"]!!.jsonObject["unary"]!!.jsonObject["machine.MachineService/EtcdStatus"], machine["unary"]!!.jsonObject["machine.MachineService/EtcdStatus"])
    assertEquals(once, DemoHostFigures.rewrite(once, mapOf("cp-1" to node)))
  }

  @Test
  fun theSharesAreTheAllocatableOfEachNode() {
    val cluster =
      Json.parseToJsonElement(
          """{"lists":{"v1/nodes":[{"metadata":{"name":"worker-1"},"status":{"capacity":{"cpu":"16","memory":"63574064Ki"},"allocatable":{"cpu":"8","ephemeral-storage":"511036448768","memory":"16Gi"}}}],
            "metrics.k8s.io/v1beta1/nodes":[{"metadata":{"name":"worker-1"},"usage":{"cpu":"504915554n","memory":"992536Ki"}}]}}"""
        )
        .jsonObject
    assertEquals(mapOf("worker-1" to NodeShare(8, 16L * 1024 * 1024, 992_536, 511_036_448_768)), DemoHostFigures.shares(cluster))
  }
}
