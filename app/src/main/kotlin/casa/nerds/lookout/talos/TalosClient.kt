package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import com.google.protobuf.Empty
import dev.talos.api.machine.Image
import dev.talos.api.machine.Machine
import java.io.StringReader
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transform
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.jsse.provider.BouncyCastleJsseProvider
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter

/** A service of a machine: its [lastMessage] is of its health check, its [event] what Talos last did about it, at [eventAt]. */
data class TalosService(val id: String, val state: String, val healthy: Boolean?, val lastMessage: String, val event: String? = null, val eventAt: Instant? = null) {
  /** Whether it runs, or finished what it had to do. */
  val settled: Boolean
    get() = state in SETTLED

  /** What keeps it down, in the words of Talos: what it waits for or how it failed, else what its health check met; null when it is well, or when nothing says. */
  val why: String?
    get() = (if (settled) lastMessage.takeIf { healthy == false } else event ?: lastMessage)?.trim()?.ifEmpty { null }

  private companion object {
    val SETTLED = setOf("Running", "Finished")
  }
}

/** [address] is the host of the member's first client URL, which the `node` header can reach. */
data class TalosEtcdMember(val hostname: String, val id: Long, val isLearner: Boolean, val address: String? = null)

data class TalosNodeInfo(
  val hostname: String?,
  val version: String?,
  val arch: String?,
  val platform: String?,
  /** Talos runs etcd on control plane machines only. */
  val runsEtcd: Boolean,
  val services: List<TalosService>,
  /** The 1 minute load and the CPUs that share it; null and 0 when the machine did not tell. */
  val load1: Double? = null,
  val cpus: Int = 0,
  /** When it last started; null when it did not tell. */
  val started: Instant? = null,
) {
  /** The services that report themselves unhealthy, or that neither run nor finished. */
  val unhealthyServices: List<String>
    get() = down.map { it.id }

  /** The one of them to look at first, with why: "cri: Waiting for TPM to be locked". One that waits for another service only follows it. Null when none says why. */
  val cause: String?
    get() = down.filter { it.why != null }.let { told -> told.firstOrNull { FOLLOWS !in it.why.orEmpty() } ?: told.firstOrNull() }?.let { "${it.id}: ${it.why}" }

  private val down: List<TalosService>
    get() = services.filter { it.healthy == false || !it.settled }

  private companion object {
    /** What Talos writes of a service that waits for another: `Waiting for service "cri" to be "up"`. */
    const val FOLLOWS = "for service \""
  }
}

/**
 * Read calls to the Talos API (apid) of one talosconfig context. Requests go to one endpoint,
 * the first that can be connected to ([TalosEndpoints]); a `node` header makes apid forward
 * them to another machine of the cluster. Every call goes through [grpc], which the demo cluster
 * answers from canned messages.
 */
class TalosClient(private val grpc: Grpc) {

  /** The client of [context]: its endpoints, over TLS with its keys. */
  constructor(context: ResolvedTalosContext, base: OkHttpClient = OkHttpClient()) : this(grpc(context, base))

  suspend fun node(node: String?): TalosNodeInfo = coroutineScope {
    val headers = headersFor(node)
    val empty = Empty.getDefaultInstance().toByteArray()
    // Five calls at once over the one HTTP/2 connection: a far machine costs one round trip.
    val versionCall = async { Machine.VersionResponse.parseFrom(grpc.unary("machine.MachineService/Version", empty, headers)).messagesList.firstOrNull() }
    val servicesCall = async { Machine.ServiceListResponse.parseFrom(grpc.unary("machine.MachineService/ServiceList", empty, headers)).messagesList.firstOrNull() }
    val hostnameCall = async { Machine.HostnameResponse.parseFrom(grpc.unary("machine.MachineService/Hostname", empty, headers)).messagesList.firstOrNull() }
    // The load is an extra: a machine that does not tell it still gets its version and services read.
    val loadCall = async { runCatching { Machine.LoadAvgResponse.parseFrom(grpc.unary("machine.MachineService/LoadAvg", empty, headers)).messagesList.firstOrNull() }.getOrNull() }
    val statCall = async { runCatching { Machine.SystemStatResponse.parseFrom(grpc.unary("machine.MachineService/SystemStat", empty, headers)).messagesList.firstOrNull() }.getOrNull() }
    val version = versionCall.await()
    val services = servicesCall.await()
    val hostname = hostnameCall.await()
    TalosNodeInfo(
      hostname = hostname?.hostname?.takeIf { it.isNotEmpty() },
      version = version?.version?.tag,
      arch = version?.version?.arch,
      platform = version?.platform?.name,
      runsEtcd = services?.servicesList.orEmpty().any { it.id == "etcd" },
      services =
        services?.servicesList.orEmpty().map { s ->
          // The events are kept from one state to the next: an older one says nothing of this one.
          val event = s.events.eventsList.lastOrNull()?.takeIf { it.state == s.state }
          TalosService(s.id, s.state, healthy = if (s.health.unknown) null else s.health.healthy, lastMessage = s.health.lastMessage, event = event?.msg, eventAt = event?.takeIf { it.hasTs() }?.ts?.let { Instant.ofEpochSecond(it.seconds) })
        },
      load1 = loadCall.await()?.load1,
      cpus = statCall.await()?.cpuCount ?: 0,
      started = statCall.await()?.bootTime?.takeIf { it > 0 }?.let(Instant::ofEpochSecond),
    )
  }

  /** The name the machine at [node] gives itself, or null when it gives none. */
  suspend fun hostname(node: String): String? =
    Machine.HostnameResponse.parseFrom(grpc.unary("machine.MachineService/Hostname", Empty.getDefaultInstance().toByteArray(), headersFor(node))).messagesList.firstOrNull()?.hostname?.takeIf { it.isNotEmpty() }

  /** The id of the etcd member [node] runs, as that member tells it. */
  suspend fun etcdMemberId(node: String?): Long = etcdStatus(node, MEMBER_DEADLINE).memberId

  /**
   * Members as seen by [node], which must be a control plane machine. etcd answers the list
   * only with a leader: without quorum it fails ("no leader") after several seconds.
   */
  suspend fun etcdMembers(node: String?, deadlineMs: Long? = null): List<TalosEtcdMember> {
    val request = Machine.EtcdMemberListRequest.getDefaultInstance().toByteArray()
    val response = Machine.EtcdMemberListResponse.parseFrom(grpc.unary("machine.MachineService/EtcdMemberList", request, headersFor(node), deadlineMs))
    return response.messagesList.firstOrNull()?.membersList.orEmpty().map { m ->
      TalosEtcdMember(m.hostname, m.id, m.isLearner, m.clientUrlsList.firstOrNull()?.let { runCatching { java.net.URI(it).host?.trim('[', ']') }.getOrNull() })
    }
  }

  /**
   * Every member [node] lists, each asked for its own status and alarms through its address:
   * what the etcd screen shows and the quorum guard counts. A member that does not answer
   * within [MEMBER_DEADLINE] ms comes back without a status, with why: one machine that is
   * down does not hold back what the others say. When the list does not answer within
   * [LIST_DEADLINE] ms (no leader), each control plane the cluster discovered is asked for
   * its own member instead ([EtcdMembers.listed] false); the list's failure stands when
   * discovery names none.
   */
  suspend fun etcdViews(node: String?): EtcdMembers = coroutineScope {
    // Asked at once, so the fallback costs no wait of its own; of the endpoint when [node] is silent.
    val controlPlanes = async {
      runCatching { list(CosiType.MEMBERS, node) }
        .recoverCatching { if (node != null) list(CosiType.MEMBERS, null) else throw it }
        .map { all -> all.map { it.spec(MemberSpec.serializer()) }.filter { TalosRoster.controlPlaneOf(it.machineType) == true } }
    }
    val listed =
      try {
        etcdMembers(node, LIST_DEADLINE)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val machines = controlPlanes.await().getOrNull().orEmpty().mapNotNull { m -> TalosRoster.address(m.addresses)?.let { it to m.hostname } }
        if (machines.isEmpty()) throw e
        return@coroutineScope members(machines.map { (address, hostname) -> async { ownView(address, hostname) } }.map { it.await() }, listed = false)
      }
    controlPlanes.cancel()
    members(listed.map { m -> async { view(m, m.address ?: node) } }.map { it.await() }, listed = true)
  }

  /** What one member answered: the [view] of it, and the [alarms] it knows of, every member's. */
  private class EtcdAnswer(val view: EtcdMemberView, val alarms: List<EtcdAlarm> = emptyList())

  private fun members(answers: List<EtcdAnswer>, listed: Boolean): EtcdMembers = Etcd.members(answers.map { it.view }, answers.flatMap { it.alarms }, listed)

  /** [m] with its status as the member at [at] reports it, or why it did not answer. */
  private suspend fun view(m: TalosEtcdMember, at: String?): EtcdAnswer =
    runCatching { EtcdAnswer(EtcdMemberView(m, etcdStatus(at, MEMBER_DEADLINE), emptyList(), null), knownAlarms(at)) }
      .getOrElse { EtcdAnswer(EtcdMemberView(m, null, emptyList(), silence(it))) }

  private suspend fun knownAlarms(at: String?): List<EtcdAlarm> = runCatching { etcdAlarms(at, MEMBER_DEADLINE) }.getOrDefault(emptyList())

  /** The member of the control plane at [address], known by what it says of itself: no list names it. */
  private suspend fun ownView(address: String, hostname: String): EtcdAnswer =
    runCatching { etcdStatus(address, MEMBER_DEADLINE) }
      .map { s -> EtcdAnswer(EtcdMemberView(TalosEtcdMember(hostname, s.memberId, s.isLearner, address), s, emptyList(), null), knownAlarms(address)) }
      .getOrElse { EtcdAnswer(EtcdMemberView(TalosEtcdMember(hostname, 0, false, address), null, emptyList(), silence(it))) }

  private fun silence(e: Throwable): Txt =
    if (e is java.io.InterruptedIOException) txt(R.string.etcd_member_no_answer, MEMBER_DEADLINE / 1000) else e.message?.let(::raw) ?: txt(R.string.talos_api_unreachable)

  /**
   * Sends [op] and gives the machine's answer as it came. A change to the machine, and the Talos
   * API has no dry run: callers pass the write gate first.
   */
  suspend fun send(op: TalosOp): ByteArray = grpc.unary(op.method, op.message(), headersFor(op.node), once = true, patient = op.patient)

  suspend fun etcdStatus(node: String?, deadlineMs: Long? = null): EtcdMemberStatus {
    val response = Machine.EtcdStatusResponse.parseFrom(grpc.unary("machine.MachineService/EtcdStatus", ByteArray(0), headersFor(node), deadlineMs))
    val s = response.messagesList.first().memberStatus
    return EtcdMemberStatus(s.memberId, s.dbSize, s.dbSizeInUse, s.leader, s.raftIndex, s.raftTerm, s.raftAppliedIndex, s.errorsList, s.isLearner, s.protocolVersion)
  }

  /** The alarms etcd holds, of every member whichever machine is asked, by the name it gives them (NOSPACE, CORRUPT). */
  suspend fun etcdAlarms(node: String?, deadlineMs: Long? = null): List<EtcdAlarm> {
    val response = Machine.EtcdAlarmListResponse.parseFrom(grpc.unary("machine.MachineService/EtcdAlarmList", ByteArray(0), headersFor(node), deadlineMs))
    return response.messagesList.flatMap { it.memberAlarmsList }.filter { it.alarm != Machine.EtcdMemberAlarm.AlarmType.NONE }.map { EtcdAlarm(it.memberId, it.alarm.name) }.distinct()
  }

  /** Every resource of [type] on [node], through the COSI State API that talosctl get uses. */
  suspend fun list(type: CosiType, node: String?): List<CosiResource> = list(type.namespace, type.type, node)

  /**
   * Every resource of the type named [type] in [namespace] on [node]. The server answers any
   * type an admin talosconfig may read, secrets included: callers that take the type from
   * outside go through [TalosGate] first.
   */
  suspend fun list(namespace: String, type: String, node: String?): List<CosiResource> {
    val request = cosi.resource.StateOuterClass.ListRequest.newBuilder().setNamespace(namespace).setType(type).build().toByteArray()
    return grpc.serverStream("cosi.resource.State/List", request, resourceHeaders(node)).map { resourceOf(cosi.resource.StateOuterClass.ListResponse.parseFrom(it).resource) }
  }

  /**
   * The resource [id] of the type named [type] in [namespace] on [node], or null when the machine
   * has none under that id. Like [list], it answers for any type: [TalosGate] comes first.
   */
  suspend fun get(namespace: String, type: String, id: String, node: String?): CosiResource? {
    val request = cosi.resource.StateOuterClass.GetRequest.newBuilder().setNamespace(namespace).setType(type).setId(id).build().toByteArray()
    return try {
      resourceOf(cosi.resource.StateOuterClass.GetResponse.parseFrom(grpc.unary("cosi.resource.State/Get", request, resourceHeaders(node))).resource)
    } catch (e: GrpcException) {
      if (e.code == GRPC_NOT_FOUND) null else throw e
    }
  }

  /**
   * The resources of the type named [type] in [namespace] on [node] as they change, until
   * cancelled: what exists, [CosiEvent.Bootstrapped], then every change. With [id], that one
   * resource: its state or its absence first, then its changes. [TalosGate] comes first here too.
   */
  fun watch(namespace: String, type: String, id: String?, node: String?): Flow<CosiEvent> {
    val request = cosi.resource.StateOuterClass.WatchRequest.newBuilder().setNamespace(namespace).setType(type).setApiVersion(WATCH_API)
    if (id != null) request.setId(id) else request.setOptions(cosi.resource.StateOuterClass.WatchOptions.newBuilder().setBootstrapContents(true))
    return grpc.follow("cosi.resource.State/Watch", request.build().toByteArray(), resourceHeaders(node), reopens = true).transform { message ->
      cosi.resource.StateOuterClass.WatchResponse.parseFrom(message).eventList.forEach { e ->
        when (e.eventType) {
          cosi.resource.StateOuterClass.EventType.CREATED, cosi.resource.StateOuterClass.EventType.UPDATED -> emit(CosiEvent.Put(resourceOf(e.resource)))
          cosi.resource.StateOuterClass.EventType.DESTROYED -> emit(CosiEvent.Gone(e.resource.metadata.id.ifEmpty { id.orEmpty() }))
          cosi.resource.StateOuterClass.EventType.BOOTSTRAPPED -> emit(CosiEvent.Bootstrapped)
          cosi.resource.StateOuterClass.EventType.ERRORED -> emit(CosiEvent.Failed(e.error))
          else -> Unit
        }
      }
    }
  }

  /** Load, CPU counters and memory of [node], read at once. */
  suspend fun stats(node: String?): MachineStats = coroutineScope {
    val headers = headersFor(node)
    val empty = Empty.getDefaultInstance().toByteArray()
    val load = async { Machine.LoadAvgResponse.parseFrom(grpc.unary("machine.MachineService/LoadAvg", empty, headers)).messagesList.firstOrNull() }
    val stat = async { Machine.SystemStatResponse.parseFrom(grpc.unary("machine.MachineService/SystemStat", empty, headers)).messagesList.firstOrNull() }
    val memory = async { Machine.MemoryResponse.parseFrom(grpc.unary("machine.MachineService/Memory", empty, headers)).messagesList.firstOrNull() }
    TalosMachine.stats(load.await(), stat.await(), memory.await()?.meminfo)
  }

  suspend fun processes(node: String?): List<TalosProcess> {
    val response = Machine.ProcessesResponse.parseFrom(grpc.unary("machine.MachineService/Processes", Empty.getDefaultInstance().toByteArray(), headersFor(node)))
    return TalosMachine.processes(response.messagesList.firstOrNull()?.processesList.orEmpty())
  }

  /** TCP and UDP sockets of the host network with the process that holds each: the listening ones, or every one when [all]. */
  suspend fun sockets(node: String?, all: Boolean): List<TalosSocket> {
    val request =
      Machine.NetstatRequest.newBuilder()
        .setFilter(if (all) Machine.NetstatRequest.Filter.ALL else Machine.NetstatRequest.Filter.LISTENING)
        .setFeature(Machine.NetstatRequest.Feature.newBuilder().setPid(true))
        .setL4Proto(Machine.NetstatRequest.L4proto.newBuilder().setTcp(true).setTcp6(true).setUdp(true).setUdp6(true))
        .setNetns(Machine.NetstatRequest.NetNS.newBuilder().setHostnetwork(true))
        .build()
    val response = Machine.NetstatResponse.parseFrom(grpc.unary("machine.MachineService/Netstat", request.toByteArray(), headersFor(node)))
    return TalosMachine.sockets(response.messagesList.firstOrNull()?.connectrecordList.orEmpty())
  }

  suspend fun mounts(node: String?): List<TalosMount> {
    val response = Machine.MountsResponse.parseFrom(grpc.unary("machine.MachineService/Mounts", Empty.getDefaultInstance().toByteArray(), headersFor(node)))
    return TalosMachine.mounts(response.messagesList.firstOrNull()?.statsList.orEmpty())
  }

  /**
   * What [path] holds on [node]: the entries of a directory, or the start of a file (the first
   * [TalosFileGate.READ_CAP] bytes of a text, an image whole up to [TalosFiles.IMAGE_CAP]). Every
   * path sent, the one asked for and each one a symbolic link leads to, passes [TalosFileGate]
   * first. A file whose path, or a link on the way to it, names credentials is not read at
   * all, and a text found to hold some is dropped: both come back as [FileContent.Credentials].
   * With [unlocked], which the caller passes only once the device unlock confirmed this one
   * read, such a file is read and handed back like any other.
   */
  suspend fun open(node: String?, path: String, unlocked: Boolean = false): TalosPath =
    when (val found = locate(node, path)) {
      is Located.Directory -> TalosPath.Directory(found.path, TalosMachine.entries(found.path, found.listed))
      is Located.Refused -> found.refused
      is Located.File ->
        if (found.credentials != null && !unlocked) TalosPath.File(found.path, found.size, FileContent.Credentials(found.credentials, TalosFiles.guess(found.path)))
        else read(node, found.path, found.size, unlocked)
    }

  /**
   * The bytes under the directory at [path] on [node], as its files give their size
   * (`talosctl usage`), less what [FolderSizes] leaves out; null when the machine cannot read it.
   * There may be more: Talos drops from the total each folder whose name starts the name after
   * it (`lib` before `libexec`, `1` before `10`).
   * The machine walks the whole tree and answers at its end, so there is no deadline; cancelling
   * drops the call, and the walk with it.
   */
  suspend fun folderSize(node: String?, path: String): Long? =
    FolderSizes.of(TalosFileGate.admit(path), list = { entries(node, it) }) { folder ->
      val request = Machine.DiskUsageRequest.newBuilder().setRecursionDepth(1).addPaths(folder).build().toByteArray()
      // What it could not read on the way (a file deleted meanwhile) is told apart, by its own path.
      grpc.follow("machine.MachineService/DiskUsage", request, headersFor(node)).map(Machine.DiskUsageInfo::parseFrom).toList().lastOrNull { it.name.trimEnd('/') == folder && it.error.isEmpty() }?.size
    }

  /** What the directory at [path] holds; null when the machine cannot list it, as for the folder of a pod that is gone. */
  private suspend fun entries(node: String?, path: String): List<TalosFileEntry>? =
    try {
      (open(node, path) as? TalosPath.Directory)?.entries
    } catch (e: GrpcException) {
      if (e.code == GRPC_UNKNOWN || e.code == GRPC_NOT_FOUND) null else throw e
    }

  /**
   * The regular file at [path] on [node], whole, as the machine sends it: nothing is asked
   * before [TalosDownload.chunks] is collected, and dropping the collection drops the call. The
   * path passes [TalosFileGate] as in [open], a link by where it leads; a directory or a device
   * fails with the reason. [TalosDownload.credentials] says when the place names credentials:
   * the caller takes the device unlock before it collects.
   */
  suspend fun download(node: String?, path: String): TalosDownload =
    when (val found = locate(node, path)) {
      is Located.Directory -> throw TxtException(txt(R.string.talos_file_is_directory, found.path))
      is Located.Refused -> throw TalosFileRefused(found.refused.path, found.refused.why)
      is Located.File -> TalosDownload(found.path, found.size, found.credentials, chunks(node, found.path))
    }

  private sealed interface Located {
    class Directory(val path: String, val listed: List<Machine.FileInfo>) : Located

    class File(val path: String, val size: Long, val credentials: Txt?) : Located

    class Refused(val refused: TalosPath.Refused) : Located
  }

  /** What [path] is once its symbolic links are followed, each step judged by [TalosFileGate] before it is asked for. */
  private suspend fun locate(node: String?, path: String): Located {
    var at = TalosFileGate.admit(path)
    var credentials = TalosFileGate.credentials(at)
    repeat(MAX_LINKS) {
      val request = Machine.ListRequest.newBuilder().setRoot(at).setRecursionDepth(1).build().toByteArray()
      val listed = grpc.serverStream("machine.MachineService/List", request, headersFor(node)).map(Machine.FileInfo::parseFrom)
      val first = listed.firstOrNull() ?: throw TxtException(txt(R.string.talos_file_listed_nothing, at))
      if (first.error.isNotEmpty()) throw IllegalStateException(first.error)
      when {
        first.isDir -> return Located.Directory(at, listed)
        first.link.isNotEmpty() -> {
          at = TalosFileGate.resolve(at.substringBeforeLast('/'), first.link)
          TalosFileGate.refusal(at)?.let { return Located.Refused(TalosPath.Refused(at, it)) }
          credentials = credentials ?: TalosFileGate.credentials(at)
        }
        TalosMachine.isSpecial(first.mode) -> return Located.Refused(TalosPath.Refused(at, txt(R.string.talos_file_special)))
        else -> return Located.File(at, first.size, credentials)
      }
    }
    throw TxtException(txt(R.string.talos_file_too_many_links, path))
  }

  /**
   * The etcd database of the member on [node] as it streams it, its SHA-256 appended, as
   * `talosctl etcd snapshot` takes it: nothing is asked before the flow is collected, and
   * dropping the collection drops the call.
   */
  // Deprecated in the proto, and still where a machine says why the stream failed.
  @Suppress("DEPRECATION")
  fun etcdSnapshot(node: String?): Flow<ByteArray> =
    grpc.follow("machine.MachineService/EtcdSnapshot", Machine.EtcdSnapshotRequest.getDefaultInstance().toByteArray(), headersFor(node)).map {
      val data = dev.talos.api.common.Common.Data.parseFrom(it)
      if (data.metadata.error.isNotEmpty()) throw IllegalStateException(data.metadata.error)
      data.bytes.toByteArray()
    }

  /** The bytes of the file at [path], in the pieces the machine sends. */
  private fun chunks(node: String?, path: String): Flow<ByteArray> =
    grpc
      .follow("machine.MachineService/Read", Machine.ReadRequest.newBuilder().setPath(path).build().toByteArray(), headersFor(node))
      .map { dev.talos.api.common.Common.Data.parseFrom(it).bytes.toByteArray() }

  /**
   * The Talos API sends a whole file: the call is dropped once the cap is passed. The cap is
   * that of a text until the first bytes say the file is an image small enough to preview.
   */
  private suspend fun read(node: String?, path: String, size: Long, unlocked: Boolean): TalosPath {
    val out = java.io.ByteArrayOutputStream()
    var cap = TalosFileGate.READ_CAP
    var sniffed = false
    var complete = true
    chunks(node, path)
      .takeWhile { (out.size() <= cap).also { more -> if (!more) complete = false } }
      .collect {
        out.write(it)
        if (!sniffed && out.size() >= TalosFiles.SNIFF) {
          sniffed = true
          if (TalosFiles.sniff(path, out.toByteArray()).kind == FileKind.IMAGE) cap = if (size <= TalosFiles.IMAGE_CAP) TalosFiles.IMAGE_CAP else 0
        }
      }
    return TalosMachine.file(path, size, out.toByteArray(), complete, unlocked)
  }

  /**
   * The events of [node] as it sends them, until cancelled: first the last [tail] it kept, or
   * with [after] every one that followed the event of that id, which fails when the machine no
   * longer keeps it.
   */
  fun events(node: String?, tail: Int, after: String? = null): Flow<TalosEvent> {
    val request = Machine.EventsRequest.newBuilder()
    if (after != null) request.setTailId(after) else request.setTailEvents(tail)
    return grpc.follow("machine.MachineService/Events", request.build().toByteArray(), headersFor(node), reopens = true).mapNotNull { TalosEvents.decode(Machine.Event.parseFrom(it)) }
  }

  /** Kernel messages as they are written, after the whole buffer when [replay]. */
  fun followDmesg(node: String?, replay: Boolean = true): Flow<String> =
    lines(grpc.follow("machine.MachineService/Dmesg", Machine.DmesgRequest.newBuilder().setFollow(true).setTail(!replay).build().toByteArray(), headersFor(node), reopens = true))

  /** The service's log as it is written, after its last [tail] lines (0: new lines only). */
  fun followServiceLogs(node: String?, id: String, tail: Int = 50): Flow<String> =
    lines(grpc.follow("machine.MachineService/Logs", logsRequest(id, follow = true, tail), headersFor(node), reopens = true))

  /**
   * The kernel's whole buffer as it is now, in one call that ends. The machine sends each message
   * apart: read whole and split here, they cost no hand-over each on their way to the screen.
   */
  suspend fun dmesg(node: String?): List<String> =
    split(grpc.serverStream("machine.MachineService/Dmesg", Machine.DmesgRequest.newBuilder().setFollow(false).setTail(false).build().toByteArray(), headersFor(node)))

  /** The service's last [tail] lines as they are now, in one call that ends. */
  suspend fun serviceLogs(node: String?, id: String, tail: Int): List<String> = serviceTail(node, id, tail).lines

  /** The service's last [tail] lines, and how many the machine sent, blank ones included: fewer than [tail] when it keeps no more. */
  suspend fun serviceTail(node: String?, id: String, tail: Int): TalosLines =
    splitCounted(grpc.serverStream("machine.MachineService/Logs", logsRequest(id, follow = false, tail), headersFor(node)))

  /** Data messages read whole, split into lines; a line cut across two messages is joined. */
  private fun split(messages: List<ByteArray>): List<String> = splitCounted(messages).lines

  private fun splitCounted(messages: List<ByteArray>): TalosLines {
    val text = StringBuilder()
    for (m in messages) text.append(dev.talos.api.common.Common.Data.parseFrom(m).bytes.toStringUtf8())
    val all = text.split('\n').let { if (it.lastOrNull()?.isEmpty() == true) it.dropLast(1) else it }
    return TalosLines(all.filter { it.isNotBlank() }, all.size)
  }

  // System services log in the "system" namespace, as talosctl logs reads them.
  private fun logsRequest(id: String, follow: Boolean, tail: Int) =
    Machine.LogsRequest.newBuilder().setNamespace("system").setId(id).setDriver(dev.talos.api.common.Common.ContainerDriver.CONTAINERD).setFollow(follow).setTailLines(tail).build().toByteArray()

  /** Data messages split into whole lines; a line cut across two messages is joined. */
  private fun lines(messages: Flow<ByteArray>): Flow<String> = flow {
    val carry = StringBuilder()
    messages.collect { m ->
      carry.append(dev.talos.api.common.Common.Data.parseFrom(m).bytes.toStringUtf8())
      while (true) {
        val nl = carry.indexOf("\n")
        if (nl < 0) break
        val line = carry.substring(0, nl)
        carry.delete(0, nl + 1)
        if (line.isNotBlank()) emit(line)
      }
    }
    if (carry.isNotBlank()) emit(carry.toString())
  }

  /**
   * Pulls [image] into Talos's own containerd on [node]: each step as the machine reports it,
   * then the name it stored the image under. A change to the machine: callers pass the write gate first.
   */
  fun pullImage(node: String?, image: String): Flow<Image.ImageServicePullResponse> =
    grpc.follow(TalosDebug.PULL, TalosDebug.pull(image).toByteArray(), headersFor(node)).map(Image.ImageServicePullResponse::parseFrom)

  /**
   * The debug container of [run], made from [image] as the pull named it. Nothing is sent
   * before its events are collected. A root shell on the machine: callers pass the write gate first.
   */
  fun debug(run: TalosDebugRun, image: String): TalosDebugTty = TalosDebugTty(grpc.duplex(TalosDebug.RUN, headersFor(run.node)), TalosDebug.spec(run, image))

  private fun headersFor(node: String?) = if (node != null) mapOf("node" to node) else emptyMap()

  /**
   * From Talos 1.15 a role below `os:admin` is refused a type marked sensitive, unless the call
   * says that it takes the secret values redacted. An `os:admin` gets them in full either way.
   */
  private fun resourceHeaders(node: String?) = headersFor(node) + ("x-talos-dev-redact" to "accept")

  companion object {
    private const val MAX_LINKS = 8

    /** How long one etcd member is waited for when every member is asked at once. */
    private const val MEMBER_DEADLINE = 4_000L

    /** How long etcd's member list is waited for before each control plane is asked for its own member. */
    private const val LIST_DEADLINE = 4_000L
    private const val GRPC_NOT_FOUND = 5

    /** The errors of the files of a machine come without a code of their own. */
    private const val GRPC_UNKNOWN = 2

    /** The watch version that adds the Bootstrapped and Errored events. */
    private const val WATCH_API = 1

    /**
     * Talos client keys are Ed25519 up to Talos 1.14, which Android's own TLS stack cannot sign
     * with, so the Talos connection uses Bouncy Castle for keys, certificates and TLS.
     */
    private val bc = BouncyCastleProvider()
    private val bcJsse = BouncyCastleJsseProvider(bc)

    /** A COSI resource as Lookout reads it. */
    fun resourceOf(r: cosi.resource.ResourceOuterClass.Resource): CosiResource {
      val m = r.metadata
      return CosiResource(
        id = m.id,
        yamlSpec = r.spec.yamlSpec,
        namespace = m.namespace,
        type = m.type,
        version = m.version,
        owner = m.owner,
        phase = m.phase,
        created = if (m.hasCreated()) Instant.ofEpochSecond(m.created.seconds, m.created.nanos.toLong()) else null,
        updated = if (m.hasUpdated()) Instant.ofEpochSecond(m.updated.seconds, m.updated.nanos.toLong()) else null,
        labels = m.labelsMap,
        annotations = m.annotationsMap,
      )
    }

    /** The gRPC channel of [context]: its endpoints, over TLS with its keys, with [base]'s interceptors. */
    fun grpc(context: ResolvedTalosContext, base: OkHttpClient = OkHttpClient()): Grpc {
      val first = context.endpoints.firstOrNull() ?: throw TalosconfigException(txt(R.string.talosconfig_no_endpoint, context.name))
      // One of the others that does not read is left out: the ones that do still serve.
      val urls = (listOf(url(first)) + context.endpoints.drop(1).mapNotNull { runCatching { url(it) }.getOrNull() }).distinct()
      val (ssl, trust) = tls(context)
      val http =
        base
          .newBuilder()
          .sslSocketFactory(ssl.socketFactory, trust)
          .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
          .connectTimeout(10, TimeUnit.SECONDS)
          .readTimeout(15, TimeUnit.SECONDS)
          .build()
      return Grpc(urls.first().toString().trimEnd('/'), if (urls.size == 1) http else TalosEndpoints(urls).on(http))
    }

    private fun url(endpoint: String): HttpUrl {
      val (host, port) = splitEndpoint(endpoint)
      return "https://${if (':' in host) "[$host]" else host}:$port".toHttpUrl()
    }

    fun splitEndpoint(endpoint: String): Pair<String, Int> {
      val trimmed = endpoint.removePrefix("https://")
      val bracket = trimmed.lastIndexOf(']')
      val colon = trimmed.lastIndexOf(':')
      val bareIpv6 = bracket < 0 && trimmed.count { it == ':' } > 1
      return if (!bareIpv6 && colon > bracket && colon >= 0) {
        trimmed.substring(0, colon).trim('[', ']') to trimmed.substring(colon + 1).toInt()
      } else {
        trimmed.trim('[', ']') to 50000
      }
    }

    /**
     * The key is of the type of the cluster's Talos authority: Ed25519, which Talos writes as PKCS#8
     * under a PEM label of its own, or EC, written as SEC1, the default from Talos 1.15.
     */
    fun parseTalosKey(pem: String): PrivateKey {
      val info =
        when (val read = PEMParser(StringReader(pem.replace("ED25519 PRIVATE KEY", "PRIVATE KEY"))).use { it.readObject() }) {
          is PEMKeyPair -> read.privateKeyInfo
          is PrivateKeyInfo -> read
          else -> throw TalosconfigException(txt(R.string.talosconfig_key_format))
        }
      if (info.privateKeyAlgorithm.algorithm in postQuantum) throw TalosconfigException(txt(R.string.talosconfig_key_post_quantum))
      return JcaPEMKeyConverter().setProvider(bc).getPrivateKey(info)
    }

    /** The keys of `talosctl gen config --with-pqc`, which the TLS connection does not sign with. */
    private val postQuantum = setOf(NISTObjectIdentifiers.id_ml_dsa_44, NISTObjectIdentifiers.id_ml_dsa_65, NISTObjectIdentifiers.id_ml_dsa_87)

    private fun certificates(pem: String): List<X509Certificate> =
      CertificateFactory.getInstance("X.509", bc).generateCertificates(pem.byteInputStream()).map { it as X509Certificate }.also {
        if (it.isEmpty()) throw TalosconfigException(txt(R.string.talosconfig_no_certificate_found))
      }

    private fun tls(context: ResolvedTalosContext): Pair<SSLContext, X509TrustManager> {
      val keys = KeyStore.getInstance("PKCS12", bc).apply { load(null, null) }
      keys.setKeyEntry("client", parseTalosKey(context.keyPem), CharArray(0), certificates(context.certificatePem).toTypedArray())
      val trusted = KeyStore.getInstance("PKCS12", bc).apply { load(null, null) }
      certificates(context.caPem).forEachIndexed { i, c -> trusted.setCertificateEntry("ca-$i", c) }

      val keyManagers = KeyManagerFactory.getInstance("PKIX", bcJsse).apply { init(keys, CharArray(0)) }.keyManagers
      val trust =
        TrustManagerFactory.getInstance("PKIX", bcJsse).apply { init(trusted) }.trustManagers.filterIsInstance<X509TrustManager>().first()
      val ssl = SSLContext.getInstance("TLSv1.3", bcJsse).apply { init(keyManagers, arrayOf(trust), SecureRandom()) }
      return ssl to trust
    }
  }
}

/** The [lines] of a log a machine sent, blank ones left out, and how many it [sent] with them. */
class TalosLines(val lines: List<String>, val sent: Int)
