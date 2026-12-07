package casa.nerds.lookout.demo

import casa.nerds.lookout.kube.NodeUsageParse
import dev.talos.api.machine.Machine
import java.util.Base64
import java.util.SplittableRandom
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What Kubernetes gives a machine of the demo: its allocatable cores and memory, the memory
 * metrics-server saw in use, and its disk (ephemeral storage, the size `dev/demo/capture.py`
 * gives the filesystem of /var).
 */
data class NodeShare(val cores: Int, val memoryKib: Long, val memoryUsedKib: Long? = null, val diskBytes: Long? = null)

/** What the host the capture runs on would leak into it: its processors, memory, disk sizes and kernel. */
data class HostFacts(val cpus: Int, val memoryKib: Long, val diskBytes: Set<Long>, val kernel: String)

/**
 * The machine figures Talos in Docker reads from the host's kernel (`/proc/loadavg`, `/proc/stat`,
 * `/proc/meminfo`, tmpfs mounts sized from the host's memory, and the host's disk under /var),
 * rewritten to the machine's own share as Kubernetes reports it. Each machine gets a quiet load seeded by its name, between
 * [QUIET_LOW] and [QUIET_HIGH] times its cores, but [LOOK]: a worker over its CPUs, the one
 * machine the demo gives a reason to look at.
 */
object DemoHostFigures {
  /** The worker whose load is over its CPUs: Jellyfin and the failing library backup run there. */
  const val LOOK = "worker-1"
  const val QUIET_LOW = 0.1
  const val QUIET_HIGH = 0.4

  /** The load of [LOOK] for 1, 5 and 15 minutes, in times its cores: above them and rising, under [casa.nerds.lookout.talos.LoadLevel.OVERLOAD]. */
  private val LOOK_LOAD = Triple(1.4, 1.2, 0.9)

  /** Resource types filled from the host's `/proc` with nothing of the machine's own: left out of the data set. */
  val HOST_TYPES = setOf("perf|CPUStats.perf.talos.dev", "perf|MemoryStats.perf.talos.dev")

  private const val LOAD_AVG = "machine.MachineService/LoadAvg"
  private const val SYSTEM_STAT = "machine.MachineService/SystemStat"
  private const val MEMORY = "machine.MachineService/Memory"
  private const val MOUNTS = "machine.MachineService/Mounts"

  /** The device of EPHEMERAL, the partition Talos mounts at /var, on an NVMe drive. */
  const val EPHEMERAL = "/dev/nvme0n1p6"

  /** The share of a machine's disk left free, seeded by its name. */
  const val FREE_LOW = 0.55
  const val FREE_HIGH = 0.85
  private const val BLOCK = 4096L

  /** The 1, 5 and 15 minute loads of the machine [name] with [cores], to two decimals as `/proc/loadavg` gives them. */
  fun load(name: String, cores: Int): Triple<Double, Double, Double> {
    val (one, five, fifteen) =
      if (name == LOOK) LOOK_LOAD
      else SplittableRandom(name.hashCode().toLong()).let { r -> Triple(quiet(r), quiet(r), quiet(r)) }
    return Triple(two(one * cores), two(five * cores), two(fifteen * cores))
  }

  private fun quiet(r: SplittableRandom) = QUIET_LOW + (QUIET_HIGH - QUIET_LOW) * r.nextDouble()

  private fun two(x: Double) = (x * 100).roundToInt() / 100.0

  /**
   * The unary answers of the machine [name] (call to message) with the host's figures turned to
   * [node]'s: the load, one CPU entry per core with the total their sum (the CPU count Lookout
   * shows is the number of entries), the memory, tmpfs mounts the size of half the memory, and
   * the disk under /var: its device becomes [EPHEMERAL], and every mount of its size (the
   * filesystems on it and the overlays over them) the machine's disk, a share of it free.
   * Other calls pass as they are.
   */
  fun machine(name: String, unary: Map<String, ByteArray>, node: NodeShare): Map<String, ByteArray> {
    val hostMemoryKib = unary[MEMORY]?.let { Machine.MemoryResponse.parseFrom(it).messagesList.firstOrNull()?.meminfo?.memtotal }
    return unary.mapValues { (call, message) ->
      when (call) {
        LOAD_AVG -> loadAvg(Machine.LoadAvgResponse.parseFrom(message), name, node.cores).toByteArray()
        SYSTEM_STAT -> systemStat(Machine.SystemStatResponse.parseFrom(message), node.cores).toByteArray()
        MEMORY -> memory(Machine.MemoryResponse.parseFrom(message), node).toByteArray()
        MOUNTS -> mounts(Machine.MountsResponse.parseFrom(message), name, hostMemoryKib, node).toByteArray()
        else -> message
      }
    }
  }

  private fun loadAvg(r: Machine.LoadAvgResponse, name: String, cores: Int): Machine.LoadAvgResponse {
    val (one, five, fifteen) = load(name, cores)
    return r.toBuilder().apply { for (i in 0 until messagesCount) setMessages(i, getMessages(i).toBuilder().setLoad1(one).setLoad5(five).setLoad15(fifteen)) }.build()
  }

  private fun systemStat(r: Machine.SystemStatResponse, cores: Int): Machine.SystemStatResponse =
    r.toBuilder().apply {
      for (i in 0 until messagesCount) {
        val stat = getMessages(i)
        if (stat.cpuCount == 0) continue
        val kept = List(cores) { stat.getCpu(it % stat.cpuCount) }
        setMessages(i, stat.toBuilder().clearCpu().addAllCpu(kept).setCpuTotal(sum(kept)))
      }
    }.build()

  private fun sum(cpus: List<Machine.CPUStat>): Machine.CPUStat =
    Machine.CPUStat.newBuilder()
      .setUser(cpus.sumOf { it.user })
      .setNice(cpus.sumOf { it.nice })
      .setSystem(cpus.sumOf { it.system })
      .setIdle(cpus.sumOf { it.idle })
      .setIowait(cpus.sumOf { it.iowait })
      .setIrq(cpus.sumOf { it.irq })
      .setSoftIrq(cpus.sumOf { it.softIrq })
      .setSteal(cpus.sumOf { it.steal })
      .setGuest(cpus.sumOf { it.guest })
      .setGuestNice(cpus.sumOf { it.guestNice })
      .build()

  /** The machine's memory, what its pods use taken, a third of it by default; only the totals, none of the host's other counters. */
  private fun memory(r: Machine.MemoryResponse, node: NodeShare): Machine.MemoryResponse {
    val used = (node.memoryUsedKib ?: (node.memoryKib / 3)).coerceIn(0, node.memoryKib)
    val info = Machine.MemInfo.newBuilder().setMemtotal(node.memoryKib).setMemavailable(node.memoryKib - used).setMemfree(node.memoryKib - used).build()
    return r.toBuilder().apply { for (i in 0 until messagesCount) setMessages(i, getMessages(i).toBuilder().setMeminfo(info)) }.build()
  }

  /**
   * A tmpfs without a size of its own gets half the memory: half the host's becomes half the
   * machine's, what it holds kept. The disk under /var becomes [EPHEMERAL] of the machine's size.
   */
  private fun mounts(r: Machine.MountsResponse, name: String, hostMemoryKib: Long?, node: NodeShare): Machine.MountsResponse {
    val hostHalf = hostMemoryKib?.let { it * 512 }
    val half = node.memoryKib * 512
    val disk = node.diskBytes
    val free = disk?.let { (it * SplittableRandom(name.hashCode().toLong() xor DISK_SEED).nextDouble(FREE_LOW, FREE_HIGH)).toLong() / BLOCK * BLOCK }
    return r.toBuilder().apply {
      for (i in 0 until messagesCount) {
        val m = getMessages(i).toBuilder()
        val root = m.statsList.firstOrNull { it.mountedOn == "/var" }
        for (j in 0 until m.statsCount) {
          val captured = m.getStats(j)
          val s = captured.toBuilder()
          if (captured.size == hostHalf) s.setSize(half).setAvailable((half - (captured.size - captured.available)).coerceAtLeast(0))
          if (root != null && captured.filesystem == root.filesystem) s.setFilesystem(EPHEMERAL)
          if (root != null && disk != null && free != null && captured.size == root.size) s.setSize(disk).setAvailable(free)
          m.setStats(j, s)
        }
        setMessages(i, m)
      }
    }.build()
  }

  private const val DISK_SEED = 0x5EED_D15CL

  /**
   * What still reads as [host]'s in the recorded data set, one line each, for the machines in
   * [shares]: a CPU count or a memory total that is the host's and not the machine's, a mount of
   * the host's memory or disk size, a device of the host (`/dev/mapper/`), the host's kernel. Empty when clean.
   */
  fun leaks(recorded: JsonObject, shares: Map<String, NodeShare>, host: HostFacts): List<String> =
    recorded["nodes"]!!.jsonObject.values.flatMap { n ->
      val node = n.jsonObject
      val name = node["hostname"]!!.jsonPrimitive.content
      val share = shares[name] ?: return@flatMap listOf("$name: no Kubernetes node")
      val unary = node["unary"]!!.jsonObject
      fun message(call: String) = (unary[call]?.jsonObject?.get("message") as? JsonPrimitive)?.takeIf { "status" !in unary[call]!!.jsonObject }?.let { Base64.getDecoder().decode(it.content) }
      val cpus = message(SYSTEM_STAT)?.let { Machine.SystemStatResponse.parseFrom(it).messagesList.map { s -> s.cpuCount } }.orEmpty()
      val memory = message(MEMORY)?.let { Machine.MemoryResponse.parseFrom(it).messagesList.map { s -> s.meminfo.memtotal } }.orEmpty()
      val mounts = message(MOUNTS)?.let { Machine.MountsResponse.parseFrom(it).messagesList.flatMap { s -> s.statsList } }.orEmpty()
      val hostSizes = host.diskBytes + (host.memoryKib * 512)
      listOfNotNull(
        cpus.firstOrNull { it != share.cores }?.let { "$name: $it CPUs, not its ${share.cores}" },
        memory.firstOrNull { it != share.memoryKib }?.let { "$name: $it KiB of memory, not its ${share.memoryKib}" },
        mounts.firstOrNull { it.size > 0 && it.size in hostSizes && it.size !in setOf(share.diskBytes, share.memoryKib * 512) }?.let { "$name: ${it.mountedOn} is ${it.size} bytes, the host's" },
        mounts.firstOrNull { it.filesystem.startsWith("/dev/mapper/") }?.let { "$name: ${it.mountedOn} is on ${it.filesystem}, the host's" },
      )
    } + listOfNotNull(host.kernel.takeIf { it.length > 2 && it in decodedText(recorded) }?.let { "the host's kernel, $it" })

  private fun decodedText(recorded: JsonObject): String {
    val text = recorded.toString()
    return text + Regex("\"([A-Za-z0-9+/=]{8,})\"").findAll(text).joinToString("\n") { runCatching { String(Base64.getDecoder().decode(it.groupValues[1]), Charsets.ISO_8859_1) }.getOrDefault("") }
  }

  /** What Kubernetes gives each machine, by name, from the Nodes and the node metrics of the demo's `cluster.json`. */
  fun shares(cluster: JsonObject): Map<String, NodeShare> {
    val lists = cluster["lists"]!!.jsonObject
    val used = lists["metrics.k8s.io/v1beta1/nodes"]?.jsonArray.orEmpty().associate { m ->
      m.jsonObject["metadata"]!!.jsonObject["name"]!!.jsonPrimitive.content to
        m.jsonObject["usage"]?.jsonObject?.get("memory")?.jsonPrimitive?.content?.let(NodeUsageParse::bytes)?.let { (it / 1024).roundToLong() }
    }
    return lists["v1/nodes"]!!.jsonArray.associate { n ->
      val name = n.jsonObject["metadata"]!!.jsonObject["name"]!!.jsonPrimitive.content
      val allocatable = n.jsonObject["status"]!!.jsonObject["allocatable"]!!.jsonObject
      name to
        NodeShare(
          cores = NodeUsageParse.cores(allocatable["cpu"]!!.jsonPrimitive.content)!!.roundToInt().coerceAtLeast(1),
          memoryKib = (NodeUsageParse.bytes(allocatable["memory"]!!.jsonPrimitive.content)!! / 1024).roundToLong(),
          memoryUsedKib = used[name],
          diskBytes = allocatable["ephemeral-storage"]?.jsonPrimitive?.content?.let(NodeUsageParse::bytes)?.roundToLong(),
        )
    }
  }

  /** The recorded Talos data set with every machine's host figures rewritten to its share in [shares], by hostname, and [HOST_TYPES] left out. */
  fun rewrite(recorded: JsonObject, shares: Map<String, NodeShare>): JsonObject =
    JsonObject(
      recorded.mapValues { (key, value) ->
        if (key != "nodes") value
        else JsonObject(value.jsonObject.mapValues { (_, node) -> rewriteNode(node.jsonObject, shares) })
      }
    )

  private fun rewriteNode(node: JsonObject, shares: Map<String, NodeShare>): JsonObject {
    val name = node["hostname"]!!.jsonPrimitive.content
    val share = shares[name] ?: error("no Kubernetes node for the machine $name")
    val unary = node["unary"]!!.jsonObject
    val messages = unary.mapNotNull { (call, answer) -> (answer.jsonObject["message"] as? JsonPrimitive)?.takeIf { "status" !in answer.jsonObject }?.let { call to Base64.getDecoder().decode(it.content) } }.toMap()
    val rewritten = machine(name, messages, share)
    return JsonObject(
      node.mapValues { (key, value) ->
        when (key) {
          "unary" -> JsonObject(unary.mapValues { (call, answer) -> rewritten[call]?.let { m -> buildJsonObject { put("message", Base64.getEncoder().encodeToString(m)) } } ?: answer })
          "cosi" -> JsonObject(value.jsonObject.filterKeys { it !in HOST_TYPES })
          else -> value
        }
      }
    )
  }
}
