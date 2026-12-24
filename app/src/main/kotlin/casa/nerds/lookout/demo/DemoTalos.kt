package casa.nerds.lookout.demo

import casa.nerds.lookout.R
import casa.nerds.lookout.talos.TalosCatalog
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.txt
import com.google.protobuf.Timestamp
import cosi.resource.ResourceOuterClass.Resource
import cosi.resource.StateOuterClass
import dev.talos.api.machine.Machine
import java.io.InputStream
import java.math.BigInteger
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * What the Talos API of the demo cluster answers, from the messages `DemoTalosCapture` recorded
 * of lookout-demo's machines, by the `node` header (the endpoint's machine without one): the
 * unary calls of a machine as they came, COSI lists, gets and watches from the resources of each
 * type, directories and files, service logs and events. Times in resources, events and the boot
 * time move by the time since the capture, as the Kubernetes side does. Every call that changes
 * a machine is refused with [DemoApi.READ_ONLY]; the kernel log is empty: it is the host's in
 * Docker, and stays out of the data set. A type that holds secrets ([TalosGate.locked]) is
 * refused too: the data set holds none, and a read of one gets nothing even if it did. On the
 * day of a [down], the machines answer as [DemoDown] says, and its one change is played.
 */
class DemoTalos(private val root: JsonObject, private val down: () -> DemoDown? = { null }, private val clock: () -> Instant = Instant::now) {

  /** The messages of one answer, its gRPC status, and whether the stream stays open after them, as a follow does. */
  data class Answer(val messages: List<ByteArray>, val status: Int = OK, val message: String? = null, val stays: Boolean = false)

  private val capturedAt: Instant = Instant.parse((root["capturedAt"] as JsonPrimitive).content)
  private val endpoint: String = (root["endpoint"] as JsonPrimitive).content
  private val nodes: JsonObject = root["nodes"] as JsonObject

  /** The types that hold secrets, by id, from the resource definitions. */
  private val locked: Set<String> by lazy {
    TalosCatalog.of(messages(root["definitions"]).map { TalosClient.resourceOf(Resource.parseFrom(it)) }).types.filter { TalosGate.locked(it) != null }.mapTo(HashSet()) { it.type }
  }

  private fun noSecrets() = Answer(emptyList(), FAILED_PRECONDITION, Words.say(txt(R.string.talos_locked_demo)))

  /** Hostnames to addresses: a node header may name either. */
  private val addresses: Map<String, String> = nodes.mapNotNull { (address, node) -> ((node as JsonObject)["hostname"] as? JsonPrimitive)?.contentOrNull?.let { it to address } }.toMap()

  fun answer(method: String, nodeHeader: String?, request: ByteArray): Answer {
    val address = nodeHeader?.let { addresses[it] ?: it } ?: endpoint
    val day = down()
    if (day != null && day.plays(method, address, request)) return Answer(listOf(day.played()))
    // A read, but of a database the demo does not hold: it says so rather than that nothing was changed.
    if (method == ETCD_SNAPSHOT) return Answer(emptyList(), FAILED_PRECONDITION, Words.say(txt(R.string.demo_talos_no_etcd_snapshot)))
    if (method !in READS) return Answer(emptyList(), PERMISSION_DENIED, Words.say(DemoApi.READ_ONLY))
    return day?.answer(method, address, request) { captured(method, address, request).messages } ?: captured(method, address, request)
  }

  /** What the machine at [address] answered at the capture. */
  private fun captured(method: String, address: String, request: ByteArray): Answer {
    val node = nodes[address] as? JsonObject ?: return Answer(emptyList(), UNAVAILABLE, Words.say(txt(R.string.demo_talos_no_machine, address)))
    val shift = Duration.ofSeconds(Duration.between(capturedAt, clock()).seconds)
    return when (method) {
      "cosi.resource.State/List" -> {
        val r = StateOuterClass.ListRequest.parseFrom(request)
        if (r.type in locked) return noSecrets()
        Answer(resources(node, r.namespace, r.type, shift).map { StateOuterClass.ListResponse.newBuilder().setResource(it).build().toByteArray() })
      }
      "cosi.resource.State/Get" -> {
        val r = StateOuterClass.GetRequest.parseFrom(request)
        if (r.type in locked) return noSecrets()
        resources(node, r.namespace, r.type, shift).firstOrNull { it.metadata.id == r.id }?.let { Answer(listOf(StateOuterClass.GetResponse.newBuilder().setResource(it).build().toByteArray())) }
          ?: Answer(emptyList(), NOT_FOUND, "resource ${r.type}(${r.namespace}/${r.id}@undefined) doesn't exist")
      }
      "cosi.resource.State/Watch" -> {
        val r = StateOuterClass.WatchRequest.parseFrom(request)
        if (r.type in locked) return noSecrets()
        Answer(watch(node, r, shift), stays = true)
      }
      "machine.MachineService/List" -> files(node, Machine.ListRequest.parseFrom(request).root.ifEmpty { "/" }, "list")
      "machine.MachineService/Read" -> files(node, Machine.ReadRequest.parseFrom(request).path, "read")
      "machine.MachineService/DiskUsage" -> Answer(Machine.DiskUsageRequest.parseFrom(request).pathsList.map { usage(node, it) })
      "machine.MachineService/Logs" -> {
        val r = Machine.LogsRequest.parseFrom(request)
        val lines = messages((node["logs"] as? JsonObject)?.get(r.id))
        Answer(if (r.tailLines in 1 until lines.size) lines.takeLast(r.tailLines) else if (r.follow && r.tailLines == 0) emptyList() else lines, stays = r.follow)
      }
      "machine.MachineService/Dmesg" -> Answer(emptyList(), stays = Machine.DmesgRequest.parseFrom(request).follow)
      "machine.MachineService/Events" -> Answer(messages(node["events"]).map { shiftedEvent(it, shift) }, stays = true)
      else -> unary(node, if (method == NETSTAT) "$NETSTAT#${Machine.NetstatRequest.parseFrom(request).filter.name}" else method, shift)
    }
  }

  private fun unary(node: JsonObject, key: String, shift: Duration): Answer {
    val recorded = (node["unary"] as? JsonObject)?.get(key) as? JsonObject ?: return Answer(emptyList(), UNIMPLEMENTED, Words.say(txt(R.string.demo_talos_not_held, key)))
    val status = (recorded["status"] as? JsonPrimitive)?.intOrNull
    if (status != null) return Answer(emptyList(), status, (recorded["message"] as? JsonPrimitive)?.contentOrNull)
    val message = decode(recorded["message"])
    return Answer(listOf(if (key == SYSTEM_STAT) shiftedBoot(message, shift) else message))
  }

  /** The resources of a type on a machine; the resource definitions are the same on every machine and kept once. */
  private fun resources(node: JsonObject, namespace: String, type: String, shift: Duration): List<Resource> =
    messages(if (namespace == TalosCatalog.DEFINITIONS_NAMESPACE && type == TalosCatalog.DEFINITIONS_TYPE) root["definitions"] else (node["cosi"] as? JsonObject)?.get("$namespace|$type")).map { shifted(Resource.parseFrom(it), shift) }

  /** What exists, then Bootstrapped; for one resource, its state or its absence. */
  private fun watch(node: JsonObject, request: StateOuterClass.WatchRequest, shift: Duration): List<ByteArray> {
    val all = resources(node, request.namespace, request.type, shift)
    fun event(type: StateOuterClass.EventType, resource: Resource) = StateOuterClass.WatchResponse.newBuilder().addEvent(StateOuterClass.Event.newBuilder().setEventType(type).setResource(resource)).build().toByteArray()
    if (request.hasId()) {
      val one = all.firstOrNull { it.metadata.id == request.id }
      return listOf(if (one != null) event(StateOuterClass.EventType.CREATED, one) else event(StateOuterClass.EventType.DESTROYED, Resource.newBuilder().setMetadata(cosi.resource.ResourceOuterClass.Metadata.newBuilder().setId(request.id)).build()))
    }
    return all.map { event(StateOuterClass.EventType.CREATED, it) } + event(StateOuterClass.EventType.BOOTSTRAPPED, Resource.getDefaultInstance())
  }

  private fun files(node: JsonObject, path: String, what: String): Answer {
    val held = ((node["files"] as? JsonObject)?.get(path) as? JsonObject)?.get(what) ?: return Answer(emptyList(), NOT_FOUND, Words.say(txt(R.string.demo_talos_no_file, path)))
    return Answer(messages(held))
  }

  /** What `talosctl usage` tells of [path]; a folder the demo holds no size for is empty but for itself. */
  private fun usage(node: JsonObject, path: String): ByteArray =
    Machine.DiskUsageInfo.newBuilder().setName(path).setRelativeName(".").setSize(((node["usage"] as? JsonObject)?.get(path) as? JsonPrimitive)?.longOrNull ?: 4096).build().toByteArray()

  private fun shifted(resource: Resource, shift: Duration): Resource {
    if (shift.isZero) return resource
    val m = resource.metadata.toBuilder()
    if (resource.metadata.hasCreated()) m.setCreated(moved(resource.metadata.created, shift))
    if (resource.metadata.hasUpdated()) m.setUpdated(moved(resource.metadata.updated, shift))
    return resource.toBuilder().setMetadata(m).build()
  }

  private fun moved(t: Timestamp, shift: Duration): Timestamp = t.toBuilder().setSeconds(t.seconds + shift.seconds).build()

  private fun shiftedBoot(message: ByteArray, shift: Duration): ByteArray {
    val r = Machine.SystemStatResponse.parseFrom(message).toBuilder()
    for (i in 0 until r.messagesCount) r.setMessages(i, r.getMessages(i).toBuilder().setBootTime(r.getMessages(i).bootTime + shift.seconds))
    return r.build().toByteArray()
  }

  /** The event with the time its xid id carries moved: the Events tab dates an event by its id. */
  private fun shiftedEvent(message: ByteArray, shift: Duration): ByteArray {
    val event = Machine.Event.parseFrom(message)
    return event.toBuilder().setId(Xid.shifted(event.id, shift.seconds)).build().toByteArray()
  }

  companion object {
    /** The machine calls that read; anything else changes a machine and is refused. */
    private val READS =
      setOf(
        "cosi.resource.State/List", "cosi.resource.State/Get", "cosi.resource.State/Watch",
        "machine.MachineService/Version", "machine.MachineService/Hostname", "machine.MachineService/ServiceList",
        "machine.MachineService/LoadAvg", "machine.MachineService/SystemStat", "machine.MachineService/Memory",
        "machine.MachineService/Processes", "machine.MachineService/Mounts", "machine.MachineService/Netstat",
        "machine.MachineService/EtcdMemberList", "machine.MachineService/EtcdStatus", "machine.MachineService/EtcdAlarmList",
        "machine.MachineService/List", "machine.MachineService/Read", "machine.MachineService/DiskUsage", "machine.MachineService/Logs",
        "machine.MachineService/Dmesg", "machine.MachineService/Events",
      )
    private const val NETSTAT = "machine.MachineService/Netstat"
    private const val ETCD_SNAPSHOT = "machine.MachineService/EtcdSnapshot"
    private const val SYSTEM_STAT = "machine.MachineService/SystemStat"

    private const val OK = 0
    private const val NOT_FOUND = 5
    private const val FAILED_PRECONDITION = 9
    private const val PERMISSION_DENIED = 7
    private const val UNIMPLEMENTED = 12
    private const val UNAVAILABLE = 14


    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String, down: () -> DemoDown? = { null }, clock: () -> Instant = Instant::now): DemoTalos = DemoTalos(json.parseToJsonElement(text) as JsonObject, down, clock)

    fun read(input: InputStream, down: () -> DemoDown? = { null }, clock: () -> Instant = Instant::now): DemoTalos = input.bufferedReader().use { parse(it.readText(), down, clock) }

    private fun decode(element: JsonElement?): ByteArray = Base64.getDecoder().decode((element as JsonPrimitive).content)

    private fun messages(element: JsonElement?): List<ByteArray> = (element as? JsonArray).orEmpty().map(::decode)
  }
}

/** An xid, the id of a Talos event: twelve bytes in base 32 (digits, then `a` to `v`), the first four the seconds since 1970. */
internal object Xid {
  private const val DIGITS = "0123456789abcdefghijklmnopqrstuv"
  private const val LENGTH = 20

  /** [id] with its seconds moved by [seconds]; an id that is not an xid stays as it is. */
  fun shifted(id: String, seconds: Long): String {
    if (id.length != LENGTH || id.any { it !in DIGITS } || seconds == 0L) return id
    // Twenty digits hold 100 bits: the 96 of the bytes, then four of padding.
    val value = id.fold(BigInteger.ZERO) { acc, c -> acc.shiftLeft(5).or(BigInteger.valueOf(DIGITS.indexOf(c).toLong())) }
    val time = value.shiftRight(68).toLong() + seconds
    val moved = value.andNot(BigInteger.valueOf(0xFFFFFFFFL).shiftLeft(68)).or(BigInteger.valueOf(time and 0xFFFFFFFFL).shiftLeft(68))
    return (LENGTH - 1 downTo 0).map { DIGITS[moved.shiftRight(it * 5).toInt() and 31] }.joinToString("")
  }
}
