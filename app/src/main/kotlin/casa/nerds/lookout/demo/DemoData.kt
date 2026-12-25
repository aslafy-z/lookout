package casa.nerds.lookout.demo

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The demo cluster as `dev/demo/capture.py` captured lookout-demo: discovery, every listable
 * kind keyed by `group/version/plural` (`v1/pods` for the core group), the pod table, log lines
 * by `namespace/pod/container` (`/previous` for the run before), the lines the log store kept
 * of earlier runs under the same keys, the answers of the services
 * reached through the API server's proxy, by `namespace/name:port` and path, and those of the
 * kubelets reached through it, by node and path. Every time in it is
 * as of [capturedAt]; [shifted] moves them to a later moment.
 */
class DemoData(private val root: JsonObject) {
  val capturedAt: Instant = Instant.parse(string(root["capturedAt"]) ?: error("no capturedAt"))

  val version: JsonObject = root.obj("version")

  /** `/api` and `/apis` as aggregated discovery answers them. */
  val aggregated: JsonObject = root.obj("aggregated")

  /** `/api` and `/apis` as plain JSON. */
  val documents: JsonObject = root.obj("documents")

  val podTable: JsonObject = root.obj("podTable")

  private val lists: JsonObject = root.obj("lists")
  private val logs: JsonObject = root.obj("logs")
  private val history: JsonObject = root.obj("history")
  private val services: JsonObject = root.obj("services")
  private val kubelets: JsonObject = root.obj("kubelets")

  /** The objects of `group/version/plural`, or null when the cluster did not serve that list. */
  fun list(key: String): List<JsonObject>? = DemoAdmission.list(key, (lists[key] as? JsonArray)?.mapNotNull { it as? JsonObject })

  /** The keys of every list held, `v1/pods` and `apps/v1/deployments` alike. */
  val listKeys: Set<String>
    get() = lists.keys

  fun log(namespace: String, pod: String, container: String, previous: Boolean): String? = string(logs[listOfNotNull(namespace, pod, container, "previous".takeIf { previous }).joinToString("/")])

  /** A line the log store holds, as `timestamps=true` writes one. */
  data class Stored(val pod: String, val container: String, val line: String)

  /**
   * What the log store holds of the pods of [namespace] whose name [pod] takes, of their
   * container [container] or of all: the runs the kubelet no longer has, the run before and the
   * current one, each line once.
   */
  fun stored(namespace: String, pod: (String) -> Boolean, container: String?): List<Stored> =
    logs.keys
      .map { it.removeSuffix("/previous").split("/") }
      .distinct()
      .filter { it.size == KEY_PARTS && it[0] == namespace && pod(it[1]) && (container == null || it[2] == container) }
      .flatMap { (_, name, of) ->
        val key = "$namespace/$name/$of"
        listOf(history[key], logs["$key/previous"], logs[key]).flatMap { string(it).orEmpty().lines() }.filter { it.isNotEmpty() }.distinct().map { Stored(name, of, it) }
      }

  /** What the service [service] (`namespace/name:port`) answered at [path], without its query. */
  fun service(service: String, path: String): JsonElement? = (services[service] as? JsonObject)?.get(path)

  /** What the kubelet of [node] answers at [path] (`/stats/summary`), without its query: what was captured of its volumes, with what the metrics server says each of its pods uses and a disk [DISK_USED] full, the images on it. */
  fun kubelet(node: String, path: String): JsonElement? {
    val summary = (kubelets[node] as? JsonObject)?.get(path) as? JsonObject ?: return null
    val here = list("v1/pods").orEmpty().filter { (it["spec"] as? JsonObject)?.get("nodeName")?.let(::string) == node }.mapTo(HashSet(), ::id)
    val measured = list("metrics.k8s.io/v1beta1/pods").orEmpty().filter { id(it) in here }.associate { id(it) to DemoPodUse.of(it) }
    val captured = (summary["pods"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associateBy { p -> (p["podRef"] as? JsonObject).let { "${string(it?.get("namespace"))}/${string(it?.get("name"))}" } }
    return JsonObject(summary + ("node" to JsonObject((summary["node"] as? JsonObject).orEmpty() + disk(node) + ("io" to DemoPodUse.machine(here.map { it.substringAfter('/') })))) + ("pods" to JsonArray((captured.keys + measured.keys).sorted().map { pod -> JsonObject(measured[pod].orEmpty() + captured[pod].orEmpty()) })))
  }

  /** The disk of [node], of the size its Node has. */
  private fun disk(node: String): Map<String, JsonElement> {
    val size = list("v1/nodes").orEmpty().firstOrNull { (it["metadata"] as? JsonObject)?.get("name")?.let(::string) == node }?.let { ((it["status"] as? JsonObject)?.get("capacity") as? JsonObject)?.get("ephemeral-storage") }?.let(::string)?.toLongOrNull() ?: return emptyMap()
    val used = (size * DISK_USED).toLong()
    fun fs(of: Long) = JsonObject(mapOf("capacityBytes" to JsonPrimitive(size), "usedBytes" to JsonPrimitive(of), "availableBytes" to JsonPrimitive(size - used)))
    return mapOf("fs" to fs(used), "runtime" to JsonObject(mapOf("imageFs" to fs((size * IMAGES_USED).toLong()))))
  }

  private fun id(o: JsonObject): String = (o["metadata"] as? JsonObject).let { "${string(it?.get("namespace"))}/${string(it?.get("name"))}" }

  companion object {
    private const val DISK_USED = 0.41

    /** What the images take of the disk of a machine. */
    private const val IMAGES_USED = 0.24

    private val json = Json { ignoreUnknownKeys = true }

    /** A time as the API server, Alertmanager and the log endpoint write one, to the second or finer. */
    private val TIME = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z""")

    fun parse(text: String): DemoData = DemoData(json.parseToJsonElement(text) as JsonObject)

    fun read(input: InputStream): DemoData = input.bufferedReader().use { parse(it.readText()) }

    /**
     * [element] with every time in it moved [by] later (whole seconds), its precision kept, so what was a minute
     * old at the capture is a minute old now. Helm's times move too: the seconds since the epoch
     * in the labels of its storage objects, and the times in the release a Secret of Helm holds.
     * So do the start and the end of the certificate of a TLS Secret, and the times of a policy report.
     */
    fun shifted(element: JsonElement, by: Duration): JsonElement =
      when (element) {
        is JsonObject ->
          when {
            by.isZero -> element
            string(element["owner"]) == HELM_OWNER -> JsonObject(element.mapValues { (key, value) -> if (key in HELM_EPOCHS) epochShifted(value, by) else value })
            string(element["type"]) == HELM_RELEASE -> JsonObject(element.mapValues { (key, value) -> if (key == "data") releaseShifted(value, by) else shifted(value, by) })
            string(element["type"]) == TLS_SECRET -> JsonObject(element.mapValues { (key, value) -> if (key == "data") certificateShifted(value, by) else shifted(value, by) })
            element.keys == EPOCH -> JsonObject(element + ("seconds" to JsonPrimitive((string(element["seconds"])?.toLongOrNull() ?: 0) + by.seconds)))
            else -> JsonObject(element.mapValues { shifted(it.value, by) })
          }
        is JsonArray -> JsonArray(element.map { shifted(it, by) })
        is JsonPrimitive -> if (element.isString && TIME.matches(element.content)) JsonPrimitive(shift(element.content, by)) else element
      }

    private const val HELM_OWNER = "helm"
    private const val HELM_RELEASE = "helm.sh/release.v1"
    private const val TLS_SECRET = "kubernetes.io/tls"
    private const val CERTIFICATE = "tls.crt"

    /** A UTCTime of a certificate as DER writes it, one character a byte: its tag, its length, `YYMMDDHHMMSSZ`. */
    private val DER_TIME = Regex("(\u0017\r)(\\d{12})Z")
    private val DER_SECONDS = DateTimeFormatter.ofPattern("yyMMddHHmmss").withZone(ZoneOffset.UTC)
    private val HELM_EPOCHS = setOf("createdAt", "modifiedAt")

    /** The fields of a time as the results of a policy report write one. */
    private val EPOCH = setOf("seconds", "nanos")

    private fun epochShifted(value: JsonElement, by: Duration): JsonElement = string(value)?.toLongOrNull()?.let { JsonPrimitive((it + by.seconds).toString()) } ?: value

    /** The `data` of a Secret of Helm with the times of its release moved: gzip under base64 twice, as Helm and the API server encode it. */
    private fun releaseShifted(data: JsonElement, by: Duration): JsonElement {
      val fields = data as? JsonObject ?: return data
      val stored = string(fields["release"]) ?: return data
      val release =
        runCatching {
            val zipped = Base64.getDecoder().decode(Base64.getDecoder().decode(stored))
            GZIPInputStream(zipped.inputStream()).use { it.readBytes() }.decodeToString()
          }
          .getOrNull() ?: return data
      val moved = shifted(json.parseToJsonElement(release), by).toString().encodeToByteArray()
      val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(moved) } }.toByteArray()
      return JsonObject(fields + ("release" to JsonPrimitive(Base64.getEncoder().encodeToString(Base64.getEncoder().encode(zipped)))))
    }

    /**
     * The `data` of a TLS Secret with the two times of its one certificate moved; as it is when it
     * holds none that reads. The signature stays that of the times as captured: the app checks none.
     */
    private fun certificateShifted(data: JsonElement, by: Duration): JsonElement {
      val fields = data as? JsonObject ?: return data
      val stored = string(fields[CERTIFICATE]) ?: return data
      val pem = runCatching { Base64.getDecoder().decode(stored).decodeToString().trim().lines() }.getOrNull() ?: return data
      val der = runCatching { Base64.getDecoder().decode(pem.drop(1).dropLast(1).joinToString("")).toString(Charsets.ISO_8859_1) }.getOrNull()?.ifEmpty { null } ?: return data
      val moved = DER_TIME.replace(der) { m -> m.groupValues[1] + DER_SECONDS.format(Instant.from(DER_SECONDS.parse(m.groupValues[2])).plusSeconds(by.seconds)) + "Z" }
      val body = Base64.getMimeEncoder(PEM_LINE, "\n".toByteArray()).encodeToString(moved.toByteArray(Charsets.ISO_8859_1))
      return JsonObject(fields + (CERTIFICATE to JsonPrimitive(Base64.getEncoder().encodeToString("${pem.first()}\n$body\n${pem.last()}\n".toByteArray()))))
    }

    /** The characters of a line of PEM. */
    private const val PEM_LINE = 64

    /**
     * Log lines whose first word is a time, as `timestamps=true` writes them, each moved [by]
     * later, with the times the app printed in its own words moved too ([printedShifted]): the
     * line reads as written when the store says it was.
     */
    fun shiftedLines(text: String, by: Duration): String =
      text.lineSequence().joinToString("\n") { line ->
        val time = line.substringBefore(' ')
        if (TIME.matches(time)) shift(time, by) + printedShifted(line.substring(time.length), Instant.parse(time), by) else line
      }

    /**
     * [text] with each time printed in it moved [by] later, in the shape it was printed in: ISO
     * (`2026-12-07T16:30:52`, `2026-12-07 16:30:52`), `2026/12/07 16:30:52`, `12/07/26 16:30:52`
     * and klog's `I1207 16:30:52`, read as UTC. Only a time within a day of [at], when the line was
     * written, is the line's own: a build date or an expiry stays as written. A fraction after the
     * seconds stays as written.
     */
    internal fun printedShifted(text: String, at: Instant, by: Duration): String =
      PRINTED.replace(text) { m ->
        val g = m.groups
        val local =
          runCatching {
              when {
                g["iso"] != null -> java.time.LocalDateTime.parse("${g["iso"]!!.value}T${g["isoTime"]!!.value}")
                g["ymd"] != null -> java.time.LocalDateTime.parse("${g["ymd"]!!.value.replace('/', '-')}T${g["ymdTime"]!!.value}")
                g["us"] != null -> java.time.LocalDateTime.parse("20${g["usY"]!!.value}-${g["usM"]!!.value}-${g["usD"]!!.value}T${g["usTime"]!!.value}")
                // klog prints no year: the one that puts the stamp nearest [at], so a line of 31 December read on 1 January is of the year before.
                else -> {
                  val year = at.atZone(ZoneOffset.UTC).year
                  (year - 1..year + 1)
                    .mapNotNull { y -> runCatching { java.time.LocalDateTime.parse("$y-${g["kM"]!!.value}-${g["kD"]!!.value}T${g["kTime"]!!.value}") }.getOrNull() }
                    .minByOrNull { Duration.between(it.toInstant(ZoneOffset.UTC), at).abs() }
                }
              }
            }
            .getOrNull() ?: return@replace m.value
        val printed = local.toInstant(ZoneOffset.UTC)
        if (Duration.between(printed, at).abs() > Duration.ofDays(1)) return@replace m.value
        val moved = local.plusSeconds(by.seconds)
        fun two(n: Int) = n.toString().padStart(2, '0')
        val clock = "${two(moved.hour)}:${two(moved.minute)}:${two(moved.second)}"
        when {
          g["iso"] != null -> "${moved.toLocalDate()}${g["isoSep"]!!.value}$clock"
          g["ymd"] != null -> "${moved.year}/${two(moved.monthValue)}/${two(moved.dayOfMonth)} $clock"
          g["us"] != null -> "${two(moved.monthValue)}/${two(moved.dayOfMonth)}/${two(moved.year % 100)} $clock"
          else -> "${g["kLevel"]!!.value}${two(moved.monthValue)}${two(moved.dayOfMonth)} $clock"
        }
      }

    private val PRINTED =
      Regex(
        listOf(
            """(?<![\d/-])(?<iso>\d{4}-\d\d-\d\d)(?<isoSep>[T ])(?<isoTime>\d\d:\d\d:\d\d)""",
            """(?<![\d/-])(?<ymd>\d{4}/\d\d/\d\d) (?<ymdTime>\d\d:\d\d:\d\d)""",
            """(?<![\d/-])(?<us>(?<usM>\d\d)/(?<usD>\d\d)/(?<usY>\d\d)) (?<usTime>\d\d:\d\d:\d\d)""",
            """(?<![\w])(?<kLevel>[IWEF])(?<kM>\d\d)(?<kD>\d\d) (?<kTime>\d\d:\d\d:\d\d)""",
          )
          .joinToString("|")
      )

    /** [time] moved [by], whole seconds: its fraction and the number of its digits stay as written. */
    private fun shift(time: String, by: Duration): String = SECONDS.format(Instant.parse(time).plusSeconds(by.seconds)) + time.substring(SECONDS_LENGTH)

    private val SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC)
    private const val SECONDS_LENGTH = 19
    private const val KEY_PARTS = 3

    private fun string(element: JsonElement?): String? = (element as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
  }
}
