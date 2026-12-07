package casa.nerds.lookout.demo

import java.io.InputStream
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The demo cluster as `dev/demo/capture.py` captured lookout-demo: discovery, every listable
 * kind keyed by `group/version/plural` (`v1/pods` for the core group), the pod table, log lines
 * by `namespace/pod/container` (`/previous` for the run before), and the answers of the services
 * reached through the API server's proxy, by `namespace/name:port` and path. Every time in it is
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
  private val services: JsonObject = root.obj("services")

  /** The objects of `group/version/plural`, or null when the cluster did not serve that list. */
  fun list(key: String): List<JsonObject>? = (lists[key] as? JsonArray)?.mapNotNull { it as? JsonObject }

  /** The keys of every list held, `v1/pods` and `apps/v1/deployments` alike. */
  val listKeys: Set<String>
    get() = lists.keys

  fun log(namespace: String, pod: String, container: String, previous: Boolean): String? = string(logs[listOfNotNull(namespace, pod, container, "previous".takeIf { previous }).joinToString("/")])

  /** What the service [service] (`namespace/name:port`) answered at [path], without its query. */
  fun service(service: String, path: String): JsonElement? = (services[service] as? JsonObject)?.get(path)

  companion object {
    private val json = Json { ignoreUnknownKeys = true }

    /** A time as the API server, Alertmanager and the log endpoint write one, to the second or finer. */
    private val TIME = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z""")

    fun parse(text: String): DemoData = DemoData(json.parseToJsonElement(text) as JsonObject)

    fun read(input: InputStream): DemoData = input.bufferedReader().use { parse(it.readText()) }

    /**
     * [element] with every time in it moved [by] later (whole seconds), its precision kept, so what was a minute
     * old at the capture is a minute old now.
     */
    fun shifted(element: JsonElement, by: Duration): JsonElement =
      when (element) {
        is JsonObject -> JsonObject(element.mapValues { shifted(it.value, by) })
        is JsonArray -> JsonArray(element.map { shifted(it, by) })
        is JsonPrimitive -> if (element.isString && TIME.matches(element.content)) JsonPrimitive(shift(element.content, by)) else element
      }

    /** Log lines whose first word is a time, as `timestamps=true` writes them, each moved [by] later. */
    fun shiftedLines(text: String, by: Duration): String =
      text.lineSequence().joinToString("\n") { line ->
        val time = line.substringBefore(' ')
        if (TIME.matches(time)) shift(time, by) + line.substring(time.length) else line
      }

    /** [time] moved [by], whole seconds: its fraction and the number of its digits stay as written. */
    private fun shift(time: String, by: Duration): String = SECONDS.format(Instant.parse(time).plusSeconds(by.seconds)) + time.substring(SECONDS_LENGTH)

    private val SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC)
    private const val SECONDS_LENGTH = 19

    private fun string(element: JsonElement?): String? = (element as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
  }
}
