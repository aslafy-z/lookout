package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KeptItems
import casa.nerds.lookout.kube.Labels
import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Whose lines a log store is asked for: the pod [name] when [kind] is Pod, otherwise every pod
 * named after the workload [name], past ones included. [container] narrows it to one container.
 */
data class LogSubject(val kind: String, val namespace: String, val name: String, val container: String? = null)

/** A line as a log store kept it; [fields] are what its collector read apart from the message. */
data class StoredLine(val time: Instant, val text: String, val pod: String? = null, val container: String? = null, val fields: List<Pair<String, String>> = emptyList())

/**
 * The queries Lookout asks of Loki and VictoriaLogs, and the reading of their answers.
 *
 * A pod is found by the fields its collector sets, not by its labels, which differ from one
 * chart to the next. Loki is asked by one [LokiForm] at a time. VictoriaLogs can ask for any of several
 * fields at once, so it is asked for every convention: `kubernetes.pod_namespace` (vlagent,
 * Vector), `kubernetes.namespace_name` (Fluent Bit), `k8s.namespace.name` (OpenTelemetry) and
 * the plain `namespace` of a Loki-style collector, with their `pod` and `container` fields.
 */
object LogQueries {
  private val NAMESPACE = listOf("kubernetes.pod_namespace", "kubernetes.namespace_name", "k8s.namespace.name", "namespace")
  private val POD = listOf("kubernetes.pod_name", "k8s.pod.name", "pod")
  private val CONTAINER = listOf("kubernetes.container_name", "k8s.container.name", "container")

  /** What a collector adds to a line about where it read it, which is no part of the line, when it names nothing under `kubernetes.` or `k8s.`. */
  private val COLLECTOR = setOf("namespace", "pod", "container", "node", "stream", "output_stream", "file", "filename", "source_type", "job", "service_name", "detected_level")

  /** The prefixes a collector keeps the pod of a line under. */
  private val PREFIXES = listOf("kubernetes.", "k8s.")

  /**
   * Whether the field [key] is of the collector, in a line whose pod is [prefixed] ([PREFIXES]) or not.
   * Where it is, the plain names are the application's own, but for those Vector and Fluent Bit
   * write beside the prefixed ones: the stream, the file of the kubelet and the kind of source.
   */
  private fun collected(key: String, value: String, prefixed: Boolean): Boolean =
    if (!prefixed) key in COLLECTOR
    else
      when (key) {
        "stream", "output_stream" -> value == "stdout" || value == "stderr"
        "file", "filename" -> value.startsWith("/var/log/")
        "source_type" -> value == "kubernetes_logs"
        else -> false
      }

  /** The characters Kubernetes draws the generated end of a name from. */
  private const val RAND = "[bcdfghjklmnpqrstvwxz2456789]"

  /** The kinds whose pods have names only their controller gives; those of any other are told by a prefix. */
  private val NAMING = setOf("Deployment", "ReplicaSet", "StatefulSet", "DaemonSet", "Job", "CronJob")

  /** Whether [podPattern] tells the pods of a workload of [kind] from those of a longer name. */
  fun namesPods(kind: String): Boolean = kind in NAMING

  /**
   * A regular expression (RE2) of the whole name of the pods of the workload [name]: what its
   * controller appends to it. Tighter than a prefix, which would take the pods of `web-api` for
   * those of `web`. The API server cuts what comes before the five random characters to
   * [GENERATED] ones, so a long name loses its end, or the hash or the time after it.
   */
  fun podPattern(kind: String, name: String): String {
    val base = escaped(name)
    val room = GENERATED - name.length - 1
    /** A name with [middle] between it and the random end, and as many characters of it, [part], as fit when it is cut. */
    fun generated(middle: String, part: String, longest: Int) =
      when {
        room <= 0 -> escaped("$name-".take(GENERATED)) + "$RAND{5}"
        room <= longest -> "$base-($middle-|$part{$room})$RAND{5}"
        else -> "$base-$middle-$RAND{5}"
      }
    return when (kind) {
      "Deployment" -> generated("$RAND{1,10}", RAND, longest = 10)
      "StatefulSet" -> "$base-[0-9]+"
      "CronJob" -> generated("[0-9]+", "[0-9]", longest = 8)
      "Job" -> if (room >= INDEX) "$base(-[0-9]+)?-$RAND{5}" else (listOf(escaped("$name-".take(GENERATED)) + "$RAND{5}") + (1..INDEX - 1).map { escaped(name.take(GENERATED - 2 - it)) + "-[0-9]{$it}-$RAND{5}" }).joinToString("|", "(", ")")
      "ReplicaSet", "DaemonSet" -> escaped("$name-".take(GENERATED)) + "$RAND{5}"
      else -> "$base-.+"
    }
  }

  private fun escaped(name: String) = name.replace(".", "\\.")

  /** The most characters the API server keeps before the random ones of a generated name. */
  private const val GENERATED = 58

  /** The room an Indexed Job's pods take for the index and its dash: up to 99,999. */
  private const val INDEX = 6

  /** [value] as a double-quoted string of LogQL or LogsQL. */
  private fun quoted(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

  /** The LogQL query of [subject], in one [form]. A pattern is anchored: a filter after the selector may match a part of the value. */
  fun loki(subject: LogSubject, form: LokiForm = LokiForm.LABELS): String {
    val namespace = form.namespace + "=" + quoted(subject.namespace)
    val pod = form.pod + if (subject.kind == "Pod") "=" + quoted(subject.name) else "=~" + quoted(podPattern(subject.kind, subject.name).let { if (form.filtered) "^$it$" else it })
    val container = subject.container?.let { form.container + "=" + quoted(it) }
    return if (form.filtered) listOfNotNull("{$namespace}", pod, container).joinToString(" | ") else listOfNotNull(namespace, pod, container).joinToString(",", "{", "}")
  }

  /** The LogsQL filter of [subject]. */
  fun victoria(subject: LogSubject): String {
    fun any(fields: List<String>, match: String) = fields.joinToString(" or ", "(", ")") { it + match }
    val pod = if (subject.kind == "Pod") ":=" + quoted(subject.name) else ":~" + quoted("^" + podPattern(subject.kind, subject.name) + "$")
    return listOfNotNull(any(NAMESPACE, ":=" + quoted(subject.namespace)), any(POD, pod), subject.container?.let { any(CONTAINER, ":=" + quoted(it)) }).joinToString(" ")
  }

  private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

  /** Loki's range query for the [limit] newest lines of [subject] written in [start, before). */
  fun lokiPath(subject: LogSubject, start: Instant, before: Instant, limit: Int, form: LokiForm = LokiForm.LABELS): String =
    "/loki/api/v1/query_range?query=" + enc(loki(subject, form)) + "&start=" + nanos(start) + "&end=" + nanos(before) + "&limit=$limit&direction=backward"

  /** The same of VictoriaLogs, which answers its newest lines first when given a limit. */
  fun victoriaPath(subject: LogSubject, start: Instant, before: Instant, limit: Int): String =
    "/select/logsql/query?query=" + enc(victoria(subject)) + "&start=" + enc(start.toString()) + "&end=" + enc(before.toString()) + "&limit=$limit"

  private fun nanos(t: Instant): String = (t.epochSecond.toBigInteger() * 1_000_000_000.toBigInteger() + t.nano.toBigInteger()).toString()

  private val json = Json { ignoreUnknownKeys = true }

  /** The lines of a Loki answer, newest first. Loki answers one stream per set of labels, with the structured metadata of its lines among them. */
  fun parseLoki(text: String): List<StoredLine> {
    val answer = json.decodeFromString(LokiAnswer.serializer(), text)
    if (answer.status != "success") throw TxtException(answer.error?.let(::raw) ?: txt(R.string.log_store_query_failed))
    return answer.data.result
      .flatMap { stream ->
        stream.values.mapNotNull { v ->
          val pair = v as? JsonArray ?: return@mapNotNull null
          val ns = (pair.getOrNull(0) as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
          val line = (pair.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
          StoredLine(Instant.ofEpochSecond(ns / 1_000_000_000, ns % 1_000_000_000), line, LokiForm.entries.firstNotNullOfOrNull { stream.stream[it.pod] }, LokiForm.entries.firstNotNullOfOrNull { stream.stream[it.container] })
        }
      }
      .sortedByDescending { it.time }
  }

  /**
   * The lines of a VictoriaLogs answer, one JSON object per line, newest first. A collector that
   * reads JSON logs apart stores the message and each field on its own: the fields come back
   * with the line.
   */
  fun parseVictoria(text: String): List<StoredLine> =
    text
      .lineSequence()
      .filter { it.isNotBlank() }
      .mapNotNull { raw ->
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return@mapNotNull null
        fun text(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull
        val time = text("_time")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@mapNotNull null
        val prefixed = obj.keys.any { k -> PREFIXES.any(k::startsWith) }
        val fields =
          obj.entries
            .filter { (k, _) -> !k.startsWith("_") && PREFIXES.none(k::startsWith) }
            .map { (k, v) -> k to ((v as? JsonPrimitive)?.contentOrNull ?: v.toString()) }
            .filterNot { (k, v) -> collected(k, v, prefixed) }
        StoredLine(time, text("_msg").orEmpty(), POD.firstNotNullOfOrNull(::text), CONTAINER.firstNotNullOfOrNull(::text), fields)
      }
      .sortedByDescending { it.time }
      .toList()

  /** Why a log store did not answer, in plain words. [said] is the failure as the API server or the store told it. */
  fun explain(store: String, code: Int, said: String): Txt {
    val told = said.removePrefix("HTTP $code: ").removePrefix("HTTP $code").trim()
    val detail = if (told.isEmpty()) "" else ": $told"
    return when {
      // The API server answers 503 itself when no pod backs the Service.
      code == 503 && "no endpoints" in told -> txt(R.string.log_store_no_pod, store)
      // The API server could not reach the pod behind the Service: not the store's own answer.
      code in 500..504 && UNREACHABLE.any { it in told } -> txt(R.string.log_store_unreachable, store) + detail
      code == 429 || code == 503 -> txt(R.string.log_store_overloaded, store, code)
      code == 400 || code == 422 -> txt(R.string.log_store_refused_query, store) + detail
      code == 401 && "org id" in told -> txt(R.string.log_store_tenant, store)
      code == 403 && "services/proxy" in told -> txt(R.string.log_store_no_proxy_access, store)
      code == 401 || code == 403 -> txt(R.string.log_store_login, store, code)
      code == 404 -> txt(R.string.log_store_not_found, store)
      else -> txt(R.string.log_store_answered, store, code) + detail
    }
  }

  private val UNREACHABLE = listOf("dial tcp", "error trying to reach service", "connection refused", "no route to host", "i/o timeout")
}

/**
 * Where a Loki keeps the namespace, the pod and the container of a line. When [filtered], only
 * the namespace is taken for a label of the stream, and the others are asked after the selector,
 * where Loki matches labels and structured metadata alike.
 */
enum class LokiForm(val namespace: String, val pod: String, val container: String, val filtered: Boolean) {
  /** The labels promtail's and Alloy's Kubernetes defaults set. */
  LABELS("namespace", "pod", "container", filtered = false),

  /** The pod kept as structured metadata, as Grafana's guide for Kubernetes sets it up. */
  METADATA("namespace", "pod", "container", filtered = true),

  /** The attributes of OpenTelemetry, as Loki names them. */
  OPEN_TELEMETRY("k8s_namespace_name", "k8s_pod_name", "k8s_container_name", filtered = true),
}

/**
 * The [LokiForm]s that answered with lines in one cluster: the only one asked for a subject it
 * answered, and the first tried for another, whose lines another agent may send. Those of one
 * store: another starts over.
 */
class LokiFormKept {
  private val bySubject = HashMap<LogSubject, LokiForm>()
  private var last: LokiForm? = null
  private var store: String? = null

  @Synchronized
  fun toAsk(store: String, subject: LogSubject): List<LokiForm> {
    if (store != this.store) clear()
    return bySubject[subject]?.let(::listOf) ?: (listOfNotNull(last) + LokiForm.entries).distinct()
  }

  @Synchronized
  fun answered(store: String, subject: LogSubject, form: LokiForm) {
    this.store = store
    if (bySubject.size >= SUBJECTS) bySubject.clear()
    bySubject[subject] = form
    last = form
  }

  @Synchronized
  fun clear() {
    bySubject.clear()
    last = null
    store = null
  }

  private companion object {
    const val SUBJECTS = 200
  }
}

/**
 * How a history is read, a page at a time from the newest line back. Both stores answer the
 * lines written before a time, that time left out.
 */
object LogPaging {
  const val PAGE = 500

  /** [lines] newest first; [before] is the time to ask the next page before, null when nothing older is kept. */
  data class Step(val lines: List<StoredLine>, val before: Instant?)

  /**
   * [shown] with the [page] that was asked for with [limit]. A page ends on the time of its
   * oldest line, and other lines of that same time may not have fit in it: the next page is
   * asked from just after that time and the lines already shown are left out of it. When a whole
   * page is nothing new (more than a page of lines at one time), the next one starts before it.
   */
  fun add(shown: List<StoredLine>, page: List<StoredLine>, limit: Int = PAGE): Step {
    val edge = shown.lastOrNull()?.time
    val known = if (edge == null) emptySet() else shown.takeLastWhile { it.time == edge }.toHashSet()
    val fresh = page.filter { it !in known }
    val oldest = page.lastOrNull()?.time
    val before =
      when {
        oldest == null || page.size < limit -> null
        fresh.isEmpty() -> oldest
        else -> oldest.plusNanos(1)
      }
    return Step(shown + fresh, before)
  }
}

/** Reads of the log store [integration], Loki or VictoriaLogs, through the API server proxy; [kept] is how the Loki of the cluster is asked. */
class LogStore(private val kube: KubeClient, private val integration: Integration, private val kept: LokiFormKept = LokiFormKept()) {

  /**
   * Up to [limit] lines of [subject] written in [start, before), newest first. A Loki that has
   * given no line of [subject] yet is asked in each [LokiForm] until one finds some: an empty
   * answer may only mean that its pods are no label there.
   */
  suspend fun page(subject: LogSubject, start: Instant, before: Instant, limit: Int = LogPaging.PAGE, timeoutMs: Long = TIMEOUT_MS): List<StoredLine> {
    if (integration.kind != IntegrationKind.LOKI) {
      val text = ask(LogQueries.victoriaPath(subject, start, before, limit), timeoutMs)
      return withContext(Dispatchers.Default) { LogQueries.parseVictoria(text) }
    }
    for (form in kept.toAsk(integration.id, subject)) {
      val text = ask(LogQueries.lokiPath(subject, start, before, limit, form), timeoutMs)
      val lines = withContext(Dispatchers.Default) { LogQueries.parseLoki(text) }
      if (lines.isNotEmpty()) {
        kept.answered(integration.id, subject, form)
        return lines
      }
    }
    return emptyList()
  }

  private suspend fun ask(query: String, timeoutMs: Long): String {
    val title = integration.kind.title
    return try {
      withTimeout(timeoutMs) { kube.text(integration.service!!.proxyPath(integration.pathPrefix + query), integration.headers) }
    } catch (e: TimeoutCancellationException) {
      throw TxtException(txt(R.string.log_store_timeout, title, timeoutMs / 1000))
    } catch (e: KubeApiException) {
      throw TxtException(LogQueries.explain(title, e.code, e.message.orEmpty()))
    }
  }

  companion object {
    const val TIMEOUT_MS = 20_000L
  }
}

@Serializable private data class LokiAnswer(val status: String = "", val error: String? = null, val data: LokiData = LokiData())

@Serializable private data class LokiData(@Serializable(with = KeptItems::class) val result: List<LokiStream> = emptyList())

@Serializable private data class LokiStream(@Serializable(with = Labels::class) val stream: Map<String, String> = emptyMap(), val values: JsonArray = JsonArray(emptyList()))
