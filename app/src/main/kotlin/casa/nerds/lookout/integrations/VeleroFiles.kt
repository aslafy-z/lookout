package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.time.Instant
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A file Velero keeps in its storage location about a backup or a restore ([owner] of kind [ownerKind]), by its [target] kind. */
@kotlinx.serialization.Serializable
data class VeleroFile(val namespace: String, val owner: String, val ownerKind: String, val target: String)

/** A [VeleroFile] as read: its text, ungzipped, whether it was cut to [VeleroFiles.MAX_BYTES], and when it was read. */
data class VeleroFetched(val text: String, val cut: Boolean, val at: Long)

/**
 * The files Velero keeps of a backup or a restore (its log, what it holds, its errors and
 * warnings, its volumes), read as the velero command line reads them: a DownloadRequest names
 * the file, Velero answers with a link signed for a few minutes, and the file comes gzipped from
 * the storage location. Here: the request's body, what its status says, the link's way through
 * the API server, and the reading of each file.
 */
object VeleroFiles {
  const val BACKUP_LOG = "BackupLog"
  const val BACKUP_RESOURCE_LIST = "BackupResourceList"
  const val BACKUP_RESULTS = "BackupResults"
  const val BACKUP_VOLUME_INFOS = "BackupVolumeInfos"
  const val RESTORE_LOG = "RestoreLog"
  const val RESTORE_RESULTS = "RestoreResults"

  /** The files that are logs, shown in the log view. */
  val LOGS = setOf(BACKUP_LOG, RESTORE_LOG)

  /** The most of a file kept, ungzipped: a log past it keeps its end, where a run fails. */
  const val MAX_BYTES = 16 * 1024 * 1024

  /** How many files stay in memory, the last read: the pair a page reads at once, and the ones of another it is compared with. */
  const val KEPT = 4

  /** [files] with [file] as just [read], the oldest left out past [KEPT]. */
  fun kept(files: Map<VeleroFile, VeleroFetched>, file: VeleroFile, read: VeleroFetched): Map<VeleroFile, VeleroFetched> =
    (files - file + (file to read)).entries.sortedByDescending { it.value.at }.take(KEPT).associate { it.key to it.value }

  /** What a screen of [shown] keeps of [read]: with the files it had, as those held may be dropped when the phone runs short of memory. */
  fun onScreen(before: Map<VeleroFile, VeleroFetched>, read: Map<VeleroFile, VeleroFetched>, shown: Set<VeleroFile>): Map<VeleroFile, VeleroFetched> = before + read.filterKeys { it in shown }

  /** A file read this long ago is read again rather than shown: Velero may have added to it. */
  const val FRESH_MS = 10 * 60 * 1000L

  /** A request of someone else's is used only while its link stays valid this long. */
  private const val LINK_MARGIN_S = 60L

  /** The name the velero command line gives a request about [owner]: the owner, then a random UUID. */
  fun requestName(owner: String, uuid: String): String = "$owner-$uuid"

  /** The DownloadRequest [name] of [namespace] at [version] asking for the file [target] of [owner]. */
  fun request(namespace: String, name: String, target: String, owner: String, version: String): String {
    checkTxt(name.isNotEmpty()) { txt(R.string.write_velero_no_name) }
    return buildJsonObject {
      put("apiVersion", "${VeleroPages.GROUP}/$version")
      put("kind", "DownloadRequest")
      putJsonObject("metadata") {
        put("name", name)
        put("namespace", namespace)
      }
      putJsonObject("spec") { putJsonObject("target") { put("kind", target); put("name", owner) } }
    }.toString()
  }

  /** Where a DownloadRequest stands: the link Velero signed, its refusal, or nothing yet. */
  sealed interface Answer {
    data class Link(val url: String) : Answer

    data class Refused(val message: String?) : Answer

    data object Waiting : Answer
  }

  /** What the status of the DownloadRequest [obj] says, as the velero command line reads it: a link, else a failure, else wait. */
  fun answer(obj: JsonObject): Answer {
    val status = obj["status"] as? JsonObject
    val url = status.text("downloadURL")?.ifEmpty { null }
    if (url != null) return Answer.Link(url)
    if (status.text("phase") == "Failed") return Answer.Refused(status.text("message")?.ifEmpty { null })
    return Answer.Waiting
  }

  /**
   * A request of the list answer [items] that already holds a link to [target] of [owner], still
   * valid past [now] by a minute: one the velero command line or another reader made. Used as it
   * is, and left to Velero, which deletes it once it expires.
   */
  fun reusable(items: List<JsonObject>, target: String, owner: String, now: Instant): String? =
    items.firstNotNullOfOrNull { o ->
      val spec = (o["spec"] as? JsonObject)?.get("target") as? JsonObject
      if (spec.text("kind") != target || spec.text("name") != owner) return@firstNotNullOfOrNull null
      val status = o["status"] as? JsonObject
      val until = status.text("expiration")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@firstNotNullOfOrNull null
      if (status.text("phase") != "Processed" || until.isBefore(now.plusSeconds(LINK_MARGIN_S))) return@firstNotNullOfOrNull null
      status.text("downloadURL")?.ifEmpty { null }
    }

  /**
   * The link [url] through the API server's service proxy, when its host names a Service of the
   * cluster (`<service>.<namespace>.svc`, with or without `.cluster.local`), which a phone cannot
   * resolve: the path and the signed query are kept as they are. Null for any other host, and for
   * a path with a `.` or `..` in it, which would leave the proxy for another path of the API server.
   */
  fun proxyPath(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    val match = SERVICE_HOST.matchEntire(host) ?: return null
    if (uri.path.split('/').any { it == "." || it == ".." }) return null
    val (service, namespace) = match.destructured
    val scheme = uri.scheme ?: "http"
    val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    return "/api/v1/namespaces/$namespace/services/$scheme:$service:$port/proxy${uri.rawPath.ifEmpty { "/" }}$query"
  }

  /** The Service [url] names by its host, and the port it asks: its namespace, name and port; null for another host. */
  fun service(url: String): Triple<String, String, Int>? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val (service, namespace) = SERVICE_HOST.matchEntire(uri.host ?: return null)?.destructured ?: return null
    val port = if (uri.port > 0) uri.port else if (uri.scheme == "https") 443 else 80
    return Triple(namespace, service, port)
  }

  /**
   * The pod behind port [port] of [service] and the port it listens on, from the Service and its
   * EndpointSlices ([slices]): the first ready endpoint that is a pod, at the slice's port named as
   * the Service's. Null when none is ready.
   */
  fun backend(service: JsonObject, slices: List<JsonObject>, port: Int): Pair<String, Int>? {
    val ports = ((service["spec"] as? JsonObject)?.get("ports") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val asked = ports.firstOrNull { it.text("port")?.toIntOrNull() == port } ?: return null
    val name = asked.text("name")
    for (slice in slices) {
      val slicePort = (slice["ports"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.text("name").orEmpty() == name.orEmpty() }?.text("port")?.toIntOrNull() ?: continue
      for (e in (slice["endpoints"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }) {
        val ready = (e["conditions"] as? JsonObject).text("ready") != "false"
        val ref = e["targetRef"] as? JsonObject
        if (ready && ref.text("kind") == "Pod") ref.text("name")?.let { return it to slicePort }
      }
    }
    return null
  }

  /**
   * An HTTP/1.1 GET of [url] as its own host would get it: the path and signed query as they are,
   * and the Host header the link was signed for, which a request through the API server's proxy
   * cannot keep. The connection closes after the answer.
   */
  fun httpGet(url: String): ByteArray {
    val uri = URI(url)
    val host = uri.host + if (uri.port > 0) ":${uri.port}" else ""
    val target = uri.rawPath.ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" }.orEmpty())
    return "GET $target HTTP/1.1\r\nHost: $host\r\nAccept-Encoding: identity\r\nConnection: close\r\nUser-Agent: lookout\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
  }

  /** The status code and body of an HTTP/1.1 answer read whole from a connection: by its length, chunked, or up to the close. */
  fun httpAnswer(bytes: ByteArray): Pair<Int, ByteArray> {
    val end = indexOf(bytes, "\r\n\r\n".toByteArray(), 0)
    checkTxt(end >= 0) { txt(R.string.velero_file_bad_answer) }
    val head = String(bytes, 0, end, Charsets.ISO_8859_1).split("\r\n")
    val code = head.first().split(' ').getOrNull(1)?.toIntOrNull() ?: refuseAnswer()
    val headers = head.drop(1).mapNotNull { h -> h.indexOf(':').takeIf { it > 0 }?.let { h.substring(0, it).trim().lowercase() to h.substring(it + 1).trim() } }.toMap()
    val body = bytes.copyOfRange(end + 4, bytes.size)
    if (headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true) return code to unchunk(body)
    val length = headers["content-length"]?.toIntOrNull()
    return code to if (length != null && length <= body.size) body.copyOf(length) else body
  }

  private fun refuseAnswer(): Nothing = throw casa.nerds.lookout.text.TxtException(txt(R.string.velero_file_bad_answer))

  private fun unchunk(body: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    var at = 0
    while (at < body.size) {
      val line = indexOf(body, "\r\n".toByteArray(), at)
      if (line < 0) break
      val size = String(body, at, line - at, Charsets.ISO_8859_1).substringBefore(';').trim().toIntOrNull(16) ?: break
      if (size == 0) break
      val start = line + 2
      if (start + size > body.size) break
      out.write(body, start, size)
      at = start + size + 2
    }
    return out.toByteArray()
  }

  private fun indexOf(bytes: ByteArray, what: ByteArray, from: Int): Int {
    outer@ for (i in from..bytes.size - what.size) {
      for (j in what.indices) if (bytes[i + j] != what[j]) continue@outer
      return i
    }
    return -1
  }

  /** A Service's name in the cluster's DNS: its name and its namespace. */
  private val SERVICE_HOST = Regex("([a-z0-9-]+)\\.([a-z0-9-]+)\\.svc(?:\\.cluster\\.local)?\\.?")

  /** The host of [url], to name the store that could not be reached. */
  fun host(url: String): String = runCatching { URI(url).let { u -> u.host + if (u.port > 0) ":${u.port}" else "" } }.getOrNull() ?: url

  /** [bytes] ungzipped, up to [limit] bytes; a file past it keeps its end. Bytes that are no gzip are taken as they are. */
  fun gunzip(bytes: ByteArray, limit: Int = MAX_BYTES): Pair<String, Boolean> {
    val gzipped = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
    if (!gzipped) return cut(bytes, limit)
    val out = ByteArrayOutputStream()
    var dropped = false
    GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
      val buffer = ByteArray(64 * 1024)
      while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        out.write(buffer, 0, n)
        // Keeps twice the limit at most, cut to its end once read.
        if (out.size() > 2 * limit) {
          val kept = out.toByteArray().let { it.copyOfRange(it.size - limit, it.size) }
          out.reset()
          out.write(kept)
          dropped = true
        }
      }
    }
    val (text, cut) = cut(out.toByteArray(), limit)
    return text to (cut || dropped)
  }

  private fun cut(bytes: ByteArray, limit: Int): Pair<String, Boolean> {
    if (bytes.size <= limit) return String(bytes, Charsets.UTF_8) to false
    val text = String(bytes.copyOfRange(bytes.size - limit, bytes.size), Charsets.UTF_8)
    // The first line kept is likely cut in its middle.
    return text.substringAfter('\n') to true
  }

  /** The velero command that reads [file], for a cluster Lookout may not write to. */
  fun command(file: VeleroFile): String {
    val ns = if (file.namespace == "velero") "" else " -n ${file.namespace}"
    return when (file.target) {
      BACKUP_LOG -> "velero backup logs ${file.owner}$ns"
      RESTORE_LOG -> "velero restore logs ${file.owner}$ns"
      RESTORE_RESULTS -> "velero restore describe ${file.owner}$ns"
      else -> "velero backup describe ${file.owner} --details$ns"
    }
  }

  // What a file holds

  /** The objects of a backup of one kind ([apiVersion]/[kind]), by namespace ("" for the cluster's), each with its names. */
  data class KindContents(val kind: String, val apiVersion: String, val namespaces: List<Pair<String, List<String>>>) {
    val count: Int
      get() = namespaces.sumOf { it.second.size }
  }

  /**
   * A BackupResourceList: `{"apps/v1/Deployment": ["media/jellyfin", ...], "v1/Namespace":
   * ["media"]}`, by kind, the kinds with most objects first, then by name; within a kind, by
   * namespace.
   */
  fun resourceList(text: String): List<KindContents> {
    val obj = Json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
    return obj.entries
      .map { (key, value) ->
        val kind = key.substringAfterLast('/')
        val apiVersion = key.substringBeforeLast('/', "")
        val names = (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val byNamespace = names.groupBy({ if ('/' in it) it.substringBefore('/') else "" }, { it.substringAfter('/') }).toSortedMap().map { (ns, n) -> ns to n.sorted() }
        KindContents(kind, apiVersion, byNamespace)
      }
      .sortedWith(compareBy({ -it.count }, { it.kind }, { it.apiVersion }))
  }

  /** [contents] that match [filter] in a kind, a namespace or a name, cut to what matches. */
  fun filter(contents: List<KindContents>, filter: String): List<KindContents> {
    val f = filter.trim().lowercase()
    if (f.isEmpty()) return contents
    return contents.mapNotNull { k ->
      if (f in k.kind.lowercase() || f in k.apiVersion.lowercase()) return@mapNotNull k
      val kept = k.namespaces.mapNotNull { (ns, names) -> if (f in ns.lowercase()) ns to names else names.filter { f in it.lowercase() }.takeIf { it.isNotEmpty() }?.let { ns to it } }
      kept.takeIf { it.isNotEmpty() }?.let { k.copy(namespaces = it) }
    }
  }

  /** The namespaces [contents] has objects of, by name. */
  fun namespaces(contents: List<KindContents>): List<String> = contents.flatMap { k -> k.namespaces.map { it.first } }.filter { it.isNotEmpty() }.distinct().sorted()

  /** [contents] cut to the objects of [namespace]. */
  fun within(contents: List<KindContents>, namespace: String): List<KindContents> =
    contents.mapNotNull { k -> k.namespaces.filter { it.first == namespace }.takeIf { it.isNotEmpty() }?.let { k.copy(namespaces = it) } }

  /** The resource of [of] as a filter of Velero names it: by the plural [catalog] knows, else by its kind, which the API server resolves too. */
  fun resource(of: KindContents, catalog: ApiCatalog?): String {
    val group = of.apiVersion.substringBefore('/', "")
    val name = catalog?.find(of.kind, group)?.type?.plural ?: of.kind.lowercase()
    return if (group.isEmpty()) name else "$name.$group"
  }

  /** The messages of one part of a run's results: Velero's own, the cluster's, or a namespace's. */
  data class Part(val scope: Txt, val messages: List<String>)

  /** The errors and warnings of a backup or a restore, each by part. */
  data class Results(val errors: List<Part>, val warnings: List<Part>)

  /** A BackupResults or RestoreResults: `{"errors": {"velero": [..], "cluster": [..], "namespaces": {"media": [..]}}, "warnings": {..}}`. */
  fun results(text: String): Results {
    val obj = Json.parseToJsonElement(text) as? JsonObject ?: return Results(emptyList(), emptyList())
    fun parts(e: JsonElement?): List<Part> {
      val o = e as? JsonObject ?: return emptyList()
      fun messages(x: JsonElement?) = (x as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
      return listOfNotNull(
        messages(o["velero"]).takeIf { it.isNotEmpty() }?.let { Part(txt(R.string.velero_results_velero), it) },
        messages(o["cluster"]).takeIf { it.isNotEmpty() }?.let { Part(txt(R.string.velero_results_cluster), it) },
      ) + (o["namespaces"] as? JsonObject).orEmpty().toSortedMap().mapNotNull { (ns, m) -> messages(m).takeIf { it.isNotEmpty() }?.let { Part(raw(ns), it) } }
    }
    return Results(parts(obj["errors"]), parts(obj["warnings"]))
  }

  /** One volume of a backup as BackupVolumeInfos tells it. */
  data class Volume(val claim: String, val method: String?, val result: String?, val moved: Boolean, val skipped: String?, val snapshot: String?)

  /** A BackupVolumeInfos: one object per volume, by claim (namespace/name, else the volume's name). */
  fun volumes(text: String): List<Volume> =
    (Json.parseToJsonElement(text) as? JsonArray).orEmpty().mapNotNull { e ->
      val o = e as? JsonObject ?: return@mapNotNull null
      val pod = o["pvbInfo"] as? JsonObject
      // A pod's volume of its own (an emptyDir) has no claim: it goes by its pod and its name.
      val claim =
        o.text("pvcName")?.let { n -> listOfNotNull(o.text("pvcNamespace"), n).joinToString("/") }
          ?: o.text("pvName")
          ?: pod.text("podName")?.let { p -> listOfNotNull(pod.text("podNamespace"), p).joinToString("/") + pod.text("volumeName")?.let { " · $it" }.orEmpty() }
          ?: return@mapNotNull null
      val snapshot = listOf("csiSnapshotInfo", "nativeSnapshotInfo", "snapshotDataMovementInfo", "pvbInfo").firstNotNullOfOrNull { (o[it] as? JsonObject).let { i -> i.text("snapshotHandle") ?: i.text("snapshotID") } }
      Volume(claim, o.text("backupMethod"), o.text("result"), o.text("snapshotDataMoved") == "true", o.text("skippedReason")?.takeIf { o.text("skipped") == "true" }, snapshot)
    }.sortedBy { it.claim }
}
