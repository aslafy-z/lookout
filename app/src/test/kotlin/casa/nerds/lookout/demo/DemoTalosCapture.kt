package casa.nerds.lookout.demo

import casa.nerds.lookout.talos.Grpc
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosCatalog
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.talos.Talosconfig
import com.google.protobuf.Empty
import cosi.resource.StateOuterClass
import dev.talos.api.common.Common
import dev.talos.api.machine.Machine
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Records what the machines of lookout-demo answer the calls Lookout makes, as the demo's Talos
 * data set (`assets/demo/talos.json`): the reads of each machine, every resource of every type
 * that holds no secrets, a few directories and files, service logs and events. The types
 * [TalosGate] locks are never asked for, and neither is the kernel log, which is the host's in Docker.
 * The figures a machine reads from the host's kernel are turned to its own share ([DemoHostFigures]).
 * Only `mise run dev:demo:capture` runs it, with LOOKOUT_DEMO_TALOS_CAPTURE set;
 * LOOKOUT_DEMO_TALOS_REWRITE runs that rewrite alone over the data set held, with no cluster. Any
 * other test run skips both.
 */
class DemoTalosCapture {

  @Test
  fun capture() = runBlocking {
    assumeTrue("set LOOKOUT_DEMO_TALOS_CAPTURE to write the Talos data set", System.getenv("LOOKOUT_DEMO_TALOS_CAPTURE") != null)
    val assets = assets()
    val dir = System.getenv("LOOKOUT_DEMO_DIR") ?: File(System.getProperty("user.home"), ".talos/lookout-demo").path
    val config = Talosconfig.parse(File(dir, "talosconfig").readText())
    val context = config.resolve(config.context ?: config.contexts.keys.first())
    val grpc = TalosClient.grpc(context)
    val nodes = machines(File(assets, "cluster.json"))
    val endpoint = nodes.first { it.second.startsWith("cp-") }.first

    val definitions = grpc.serverStream("cosi.resource.State/List", list(TalosCatalog.DEFINITIONS_NAMESPACE, TalosCatalog.DEFINITIONS_TYPE), emptyMap())
    val catalog = TalosCatalog.of(definitions.map { TalosClient.resourceOf(StateOuterClass.ListResponse.parseFrom(it).resource) })
    val types = catalog.types.filter { TalosGate.locked(it) == null }

    val recorded = buildJsonObject {
      put("capturedAt", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
      put("endpoint", endpoint)
      // The same on every machine: kept once.
      put("definitions", resources(definitions))
      // Every type in full on a control plane and a worker; the others keep the light ones, so the data set stays small.
      val full = setOf(endpoint, nodes.first { !it.second.startsWith("cp-") }.first)
      put("nodes", buildJsonObject {
        for ((address, hostname) in nodes) {
          val headers = mapOf("node" to address)
          put(address, buildJsonObject {
            put("hostname", hostname)
            put("unary", buildJsonObject { unary(grpc, headers).filterKeys { address in full || it !in HEAVY_CALLS }.forEach { (k, v) -> put(k, v) } })
            put("cosi", buildJsonObject {
              for (type in types) {
                if (type.type in ENDPOINT_ONLY && address != endpoint) continue
                val listed = runCatching { grpc.serverStream("cosi.resource.State/List", list(type.defaultNamespace, type.type), headers) }.getOrNull() ?: continue
                val encoded = resources(listed)
                if (listed.isNotEmpty() && (address in full || encoded.toString().length <= LIGHT)) put("${type.defaultNamespace}|${type.type}", encoded)
              }
            })
            put("files", files(grpc, headers))
            put("logs", buildJsonObject {
              val services = Machine.ServiceListResponse.parseFrom(grpc.unary("machine.MachineService/ServiceList", EMPTY, headers)).messagesList.firstOrNull()?.servicesList.orEmpty()
              for (s in services) {
                val request = Machine.LogsRequest.newBuilder().setNamespace("system").setId(s.id).setDriver(Common.ContainerDriver.CONTAINERD).setTailLines(LOG_LINES).build().toByteArray()
                runCatching { grpc.serverStream("machine.MachineService/Logs", request, headers) }.getOrNull()?.let { put(s.id, encoded(it)) }
              }
            })
            put("events", encoded(followed(grpc, "machine.MachineService/Events", Machine.EventsRequest.newBuilder().setTailEvents(EVENTS).build().toByteArray(), headers)))
          })
        }
      })
    }
    write(assets, DemoHostFigures.rewrite(recorded, shares(assets)))
  }

  @Test
  fun rewrite() {
    assumeTrue("set LOOKOUT_DEMO_TALOS_REWRITE to rewrite the host's figures in the Talos data set held", System.getenv("LOOKOUT_DEMO_TALOS_REWRITE") != null)
    val assets = assets()
    write(assets, DemoHostFigures.rewrite(kotlinx.serialization.json.Json.parseToJsonElement(File(assets, "talos.json").readText()).jsonObject, shares(assets)))
  }

  private fun assets(): File {
    val root = listOf("", "../").map { File(it) }.first { File(it, "src/main/assets/demo/cluster.json").exists() || File(it, "app/src/main/assets/demo/cluster.json").exists() }
    return listOf(File(root, "src/main/assets/demo"), File(root, "app/src/main/assets/demo")).first { it.isDirectory }
  }

  /** The figures of the host this runs on that a machine in Docker reads: processors, memory, the size of its disks, its kernel. */
  private fun host(): HostFacts {
    val memory = File("/proc/meminfo").readLines().first { it.startsWith("MemTotal:") }.split(Regex("\\s+"))[1].toLong()
    val disks = listOf("/", "/var/lib/docker").map { File(it).totalSpace }.filter { it > 0 }.toSet()
    return HostFacts(Runtime.getRuntime().availableProcessors(), memory, disks, System.getProperty("os.version").orEmpty())
  }

  private fun shares(assets: File) = DemoHostFigures.shares(kotlinx.serialization.json.Json.parseToJsonElement(File(assets, "cluster.json").readText()).jsonObject)

  private fun write(assets: File, recorded: JsonObject) {
    val text = recorded.toString()
    check(text)
    val leaks = DemoHostFigures.leaks(recorded, shares(assets), host())
    check(leaks.isEmpty()) { "the Talos capture holds figures of this host: ${leaks.joinToString("; ")}" }
    File(assets, "talos.json").writeText(text + "\n")
    println("talos.json: ${text.length / 1024} KiB")
  }

  /** The machines of the captured cluster: InternalIP and name of each Node. */
  private fun machines(cluster: File): List<Pair<String, String>> {
    val nodes = kotlinx.serialization.json.Json.parseToJsonElement(cluster.readText()).jsonObject["lists"]!!.jsonObject["v1/nodes"]!!.jsonArray
    return nodes.map { n ->
      val o = n.jsonObject
      val address = o["status"]!!.jsonObject["addresses"]!!.jsonArray.map { it.jsonObject }.first { it["type"]!!.jsonPrimitive.content == "InternalIP" }["address"]!!.jsonPrimitive.content
      address to o["metadata"]!!.jsonObject["name"]!!.jsonPrimitive.content
    }.sortedBy { it.second }
  }

  /** The reads of one machine, each as its answer or the status it failed with (etcd on a worker). */
  private suspend fun unary(grpc: Grpc, headers: Map<String, String>): Map<String, JsonElement> {
    val calls =
      listOf("Version", "Hostname", "ServiceList", "LoadAvg", "SystemStat", "Memory", "Processes", "Mounts", "EtcdMemberList", "EtcdStatus", "EtcdAlarmList").map { "machine.MachineService/$it" to EMPTY } +
        listOf(Machine.NetstatRequest.Filter.LISTENING, Machine.NetstatRequest.Filter.ALL).map { filter ->
          "machine.MachineService/Netstat#${filter.name}" to
            Machine.NetstatRequest.newBuilder()
              .setFilter(filter)
              .setFeature(Machine.NetstatRequest.Feature.newBuilder().setPid(true))
              .setL4Proto(Machine.NetstatRequest.L4proto.newBuilder().setTcp(true).setTcp6(true).setUdp(true).setUdp6(true))
              .setNetns(Machine.NetstatRequest.NetNS.newBuilder().setHostnetwork(true))
              .build()
              .toByteArray()
        }
    return calls.associate { (key, request) ->
      key to
        try {
          buildJsonObject { put("message", Base64.getEncoder().encodeToString(grpc.unary(key.substringBefore('#'), request, headers))) }
        } catch (e: GrpcException) {
          buildJsonObject {
            put("status", e.code)
            put("message", e.message)
          }
        }
    }
  }

  /** The directories and files the demo opens: each listed as the Files screen lists it, the files read too. */
  private suspend fun files(grpc: Grpc, headers: Map<String, String>): JsonObject = buildJsonObject {
    for (path in DIRECTORIES + FILES + BINARIES) {
      val listed = runCatching { grpc.serverStream("machine.MachineService/List", Machine.ListRequest.newBuilder().setRoot(path).setRecursionDepth(1).build().toByteArray(), headers) }.getOrNull() ?: continue
      put(path, buildJsonObject {
        put("list", encoded(listed))
        if (path in FILES) runCatching { grpc.serverStream("machine.MachineService/Read", Machine.ReadRequest.newBuilder().setPath(path).build().toByteArray(), headers) }.getOrNull()?.let { put("read", encoded(it)) }
        // A program is not text: its first bytes are enough for the screen to say so.
        if (path in BINARIES) put("read", encoded(listOf(Common.Data.newBuilder().setBytes(com.google.protobuf.ByteString.copyFrom(firstBytes(grpc, path, headers))).build().toByteArray())))
      })
    }
  }

  private suspend fun firstBytes(grpc: Grpc, path: String, headers: Map<String, String>): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    withTimeoutOrNull(FOLLOW_MS) { grpc.follow("machine.MachineService/Read", Machine.ReadRequest.newBuilder().setPath(path).build().toByteArray(), headers).collect { if (out.size() < BINARY_BYTES) out.write(Common.Data.parseFrom(it).bytes.toByteArray()) } }
    return out.toByteArray().copyOf(minOf(out.size(), BINARY_BYTES))
  }

  /** The messages a stream that never ends sends in its first moments: what it replays. */
  private suspend fun followed(grpc: Grpc, method: String, request: ByteArray, headers: Map<String, String>): List<ByteArray> {
    val got = mutableListOf<ByteArray>()
    withTimeoutOrNull(FOLLOW_MS) { grpc.follow(method, request, headers).collect { got += it } }
    return got
  }

  private fun resources(messages: List<ByteArray>): JsonArray = JsonArray(messages.map { JsonPrimitive(Base64.getEncoder().encodeToString(StateOuterClass.ListResponse.parseFrom(it).resource.toByteArray())) })

  private fun encoded(messages: List<ByteArray>): JsonArray = JsonArray(messages.map { JsonPrimitive(Base64.getEncoder().encodeToString(it)) })

  private fun list(namespace: String, type: String) = StateOuterClass.ListRequest.newBuilder().setNamespace(namespace).setType(type).build().toByteArray()

  /** Fails on anything that names the machine or the person the capture ran on: the text and every message decoded. */
  private fun check(text: String) {
    val decoded = Regex("\"([A-Za-z0-9+/=]{8,})\"").findAll(text).joinToString("\n") { runCatching { String(Base64.getDecoder().decode(it.groupValues[1]), Charsets.ISO_8859_1) }.getOrDefault("") }
    val words = listOfNotNull(System.getenv("USER"), System.getProperty("user.home"), java.net.InetAddress.getLocalHost().hostName).filter { it.length > 2 }
    for (word in words) check(word !in text && word !in decoded) { "the Talos capture holds '$word': scrub it before committing" }
    for (secret in listOf("PRIVATE KEY", "token-secret")) check(secret !in decoded) { "the Talos capture holds key material ('$secret'): leave its type out" }
  }

  private companion object {
    val EMPTY: ByteArray = Empty.getDefaultInstance().toByteArray()
    const val LOG_LINES = 20

    /** The size, in characters of base 64, under which a type is kept on every machine. */
    const val LIGHT = 8_000

    /** The software bill of materials: the same on every machine, and the heaviest type by far. */
    val ENDPOINT_ONLY = setOf("SBOMItems.talos.dev")

    /** Calls whose answers weigh the most, kept for the two machines kept in full. */
    val HEAVY_CALLS = setOf("machine.MachineService/Netstat#ALL")
    const val EVENTS = 40
    const val FOLLOW_MS = 3_000L
    const val BINARY_BYTES = 4096
    val DIRECTORIES = listOf("/", "/etc", "/etc/kubernetes", "/usr", "/usr/bin", "/var", "/var/log", "/system")
    val FILES = listOf("/etc/hosts", "/etc/os-release", "/etc/resolv.conf", "/etc/hostname", "/etc/extensions.yaml")
    val BINARIES = listOf("/usr/bin/containerd")
  }
}
