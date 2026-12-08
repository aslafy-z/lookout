package casa.nerds.lookout.demo

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl

/**
 * What the API server of the demo cluster answers, from [data]: reads of lists, of objects, of
 * the pod table, of discovery, of logs and of the services and kubelets behind the proxy, every time in them
 * moved by the time since the capture, so the cluster is as old at every read as it was then.
 * Every list is allowed. Every change is refused with [READ_ONLY]: nothing is ever written, not
 * even pretended. While [quiet] says so, the answers are those of [DemoQuiet]. With [machines]
 * above zero the node list holds that many made-up nodes more.
 */
class DemoApi(private val data: DemoData, private val quiet: () -> Boolean = { false }, private val machines: () -> Int = { 0 }, private val clock: () -> Instant = Instant::now) {

  /** The made-up nodes that follow the demo's own, by how many were asked for ([DemoFleet]). */
  private var fleet: Pair<Int, List<JsonObject>> = 0 to emptyList()

  private fun fleet(): List<JsonObject> {
    val count = machines()
    if (fleet.first != count) fleet = count to DemoFleet.nodes(count, data.capturedAt)
    return fleet.second
  }

  /** One answer: [stays] keeps the stream open after [body], as a watch or a followed log does, until the call is left. */
  data class Answer(val code: Int, val body: String, val contentType: String = JSON, val stays: Boolean = false)

  fun answer(method: String, url: HttpUrl, accept: String?, body: String?, upgrade: Boolean): Answer {
    val path = url.pathSegments.filter { it.isNotEmpty() }
    if (method == "POST" && path == REVIEWS + "selfsubjectaccessreviews") return ok(review(body, allowed = true))
    if (method == "POST" && path == REVIEWS + "selfsubjectrulesreviews") return ok(rules(body))
    if (method != "GET" || upgrade) return status(FORBIDDEN, Words.say(READ_ONLY), "Forbidden")
    val shift = Duration.ofSeconds(Duration.between(data.capturedAt, clock()).seconds)
    return when {
      path == listOf("version") -> ok(data.version)
      path == listOf("api") || path == listOf("apis") -> discovery("/" + path.single(), accept)
      path.firstOrNull() == "api" && path.size >= 2 -> resource(path[1], path.drop(2), url, accept, shift)
      path.firstOrNull() == "apis" && path.size >= 3 -> resource("${path[1]}/${path[2]}", path.drop(3), url, accept, shift)
      else -> notFound()
    }
  }

  private fun discovery(path: String, accept: String?): Answer {
    val doc = if (accept.orEmpty().contains("apidiscovery.k8s.io")) data.aggregated[path] else data.documents[path]
    return doc?.let(::ok) ?: notFound()
  }

  /** A path under one group version: a list, an object, or a subresource of one. */
  private fun resource(groupVersion: String, rest: List<String>, url: HttpUrl, accept: String?, shift: Duration): Answer {
    // `namespaces/x/pods` is the pods of x; `namespaces/x` alone is the namespace x.
    val namespaced = rest.size >= 3 && rest[0] == "namespaces"
    val namespace = if (namespaced) rest[1] else null
    val parts = if (namespaced) rest.drop(2) else rest
    val plural = parts.firstOrNull() ?: return notFound()
    val name = parts.getOrNull(1)
    val sub = parts.drop(2)
    val listed = data.list("$groupVersion/$plural")?.let { if (quiet()) DemoQuiet.list("$groupVersion/$plural", it, data.capturedAt) else it } ?: return notFound()
    val objects = if (groupVersion == "v1" && plural == "nodes") listed + fleet() else listed
    if (name == null) return list(groupVersion, plural, objects, namespace, url, accept, shift)
    val obj = objects.firstOrNull { meta(it, "name") == name && (namespace == null || meta(it, "namespace") == namespace) }
    if (plural == "services" && sub.firstOrNull() == "proxy" && namespace != null) return proxied("$namespace/$name", sub.drop(1), shift)
    obj ?: return status(NOT_FOUND, "$plural \"$name\" not found", "NotFound")
    return when {
      sub.isEmpty() || sub == listOf("status") -> ok(obj, shift)
      plural == "pods" && sub == listOf("log") -> log(obj, url, shift)
      plural == "nodes" && sub.firstOrNull() == "proxy" -> data.kubelet(name, "/" + sub.drop(1).joinToString("/"))?.let { ok(if (quiet()) DemoQuiet.kubelet(it) else it, shift) } ?: notFound()
      else -> notFound()
    }
  }

  private fun list(groupVersion: String, plural: String, objects: List<JsonObject>, namespace: String?, url: HttpUrl, accept: String?, shift: Duration): Answer {
    val labels = url.queryParameter("labelSelector")?.let(Selector::labels)
    val fields = url.queryParameter("fieldSelector")?.let(Selector::fields)
    val picked = objects.filter { (namespace == null || meta(it, "namespace") == namespace) && (labels == null || labels(it)) && (fields == null || fields(it)) }
    // Nothing changes in the demo: a watch sends nothing and is not closed.
    if (url.queryParameter("watch").let { it == "1" || it == "true" }) return Answer(OK, "", stays = true)
    val wanted = accept.orEmpty()
    if (plural == "pods" && wanted.contains("as=Table")) return ok(table(picked), shift)
    if (wanted.contains("as=PartialObjectMetadataList")) return ok(listDoc("PartialObjectMetadataList", "meta.k8s.io/v1", picked.map(::partial)), shift)
    val kind = picked.firstOrNull()?.let { (it["kind"] as? JsonPrimitive)?.contentOrNull }?.let { it + "List" } ?: "List"
    return ok(listDoc(kind, groupVersion, picked), shift)
  }

  private fun listDoc(kind: String, apiVersion: String, items: List<JsonObject>): JsonObject = buildJsonObject {
    put("kind", kind)
    put("apiVersion", apiVersion)
    putJsonObject("metadata") { put("resourceVersion", RESOURCE_VERSION) }
    put("items", JsonArray(items))
  }

  private fun partial(obj: JsonObject): JsonObject = buildJsonObject {
    put("kind", "PartialObjectMetadata")
    put("apiVersion", "meta.k8s.io/v1")
    put("metadata", obj["metadata"] ?: JsonObject(emptyMap()))
  }

  /** The rows of the captured pod table for [pods], each with its pod's metadata, as `includeObject=Metadata` asks. */
  private fun table(pods: List<JsonObject>): JsonObject {
    val rows = (data.podTable["rows"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associateBy { "${it.str("namespace")}/${it.str("name")}" }
    return buildJsonObject {
      put("kind", "Table")
      put("apiVersion", "meta.k8s.io/v1")
      putJsonObject("metadata") { put("resourceVersion", RESOURCE_VERSION) }
      put("columnDefinitions", data.podTable["columnDefinitions"] ?: JsonArray(emptyList()))
      putJsonArray("rows") {
        pods.forEach { pod ->
          val row = rows["${meta(pod, "namespace")}/${meta(pod, "name")}"] ?: return@forEach
          add(buildJsonObject {
            put("cells", row["cells"] ?: JsonArray(emptyList()))
            put("object", partial(pod))
          })
        }
      }
    }
  }

  /** The canned lines of a container, the last `tailLines` of them or those from `sinceTime` on; a followed log then stays open. */
  private fun log(pod: JsonObject, url: HttpUrl, shift: Duration): Answer {
    val namespace = meta(pod, "namespace").orEmpty()
    val name = meta(pod, "name").orEmpty()
    val container = url.queryParameter("container") ?: firstContainer(pod) ?: return status(BAD_REQUEST, "a container name must be specified for pod $name", "BadRequest")
    val previous = url.queryParameter("previous") == "true"
    val text = data.log(namespace, name, container, previous)
    if (text == null && previous) return status(BAD_REQUEST, "previous terminated container \"$container\" in pod \"$name\" not found", "BadRequest")
    var lines = DemoData.shiftedLines(text.orEmpty(), shift).lines().filter { it.isNotEmpty() }
    url.queryParameter("sinceTime")?.let { since -> runCatching { Instant.parse(since) }.getOrNull()?.let { at -> lines = lines.filter { line -> runCatching { !Instant.parse(line.substringBefore(' ')).isBefore(at) }.getOrDefault(true) } } }
    url.queryParameter("tailLines")?.toIntOrNull()?.let { lines = lines.takeLast(it) }
    val body = lines.joinToString("") { it + "\n" }
    return Answer(OK, body, contentType = "text/plain", stays = url.queryParameter("follow") == "true")
  }

  /** What a service answered at the capture; anything else it was never asked for is not there. */
  private fun proxied(service: String, path: List<String>, shift: Duration): Answer {
    val at = "/" + path.joinToString("/")
    return data.service(service, at)?.let { ok(if (quiet()) DemoQuiet.service(at, it) else it, shift) } ?: notFound()
  }

  private fun firstContainer(pod: JsonObject): String? = (((pod["spec"] as? JsonObject)?.get("containers") as? JsonArray)?.firstOrNull() as? JsonObject)?.str("name")

  private fun review(body: String?, allowed: Boolean): JsonObject {
    val asked = body?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: JsonObject(emptyMap())
    return JsonObject(asked + ("status" to buildJsonObject { put("allowed", allowed) }))
  }

  private fun rules(body: String?): JsonObject {
    val asked = body?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: JsonObject(emptyMap())
    val everything = buildJsonObject {
      put("verbs", buildJsonArray { add(JsonPrimitive("*")) })
      put("apiGroups", buildJsonArray { add(JsonPrimitive("*")) })
      put("resources", buildJsonArray { add(JsonPrimitive("*")) })
    }
    return JsonObject(
      asked +
        ("status" to
          buildJsonObject {
            put("resourceRules", buildJsonArray { add(everything) })
            put("nonResourceRules", JsonArray(emptyList()))
            put("incomplete", false)
          })
    )
  }

  private fun ok(element: JsonElement, shift: Duration = Duration.ZERO): Answer = Answer(OK, DemoData.shifted(element, shift).toString())

  private fun notFound(): Answer = status(NOT_FOUND, "the server could not find the requested resource", "NotFound")

  private fun status(code: Int, message: String, reason: String): Answer =
    Answer(
      code,
      buildJsonObject {
          put("kind", "Status")
          put("apiVersion", "v1")
          put("status", "Failure")
          put("message", message)
          put("reason", reason)
          put("code", code)
        }
        .toString(),
    )

  companion object {
    /** What every change asked of the demo cluster gets. */
    val READ_ONLY: Txt = txt(R.string.demo_read_only)

    private const val JSON = "application/json"
    private const val OK = 200
    private const val BAD_REQUEST = 400
    private const val FORBIDDEN = 403
    private const val NOT_FOUND = 404
    private const val RESOURCE_VERSION = "1"
    private val REVIEWS = listOf("apis", "authorization.k8s.io", "v1")

    private fun meta(obj: JsonObject, field: String): String? = (obj["metadata"] as? JsonObject)?.str(field)

    private fun JsonObject.str(field: String): String? = (this[field] as? JsonPrimitive)?.contentOrNull
  }
}

/** The label and field selectors of a list request, as the API server reads them. */
internal object Selector {

  /** `a=b`, `a==b`, `a!=b`, `a in (x,y)`, `a notin (x,y)`, `a` and `!a`, joined by commas. */
  fun labels(selector: String): (JsonObject) -> Boolean {
    val terms = split(selector).map { label(it.trim()) }
    return { obj -> terms.all { it(obj) } }
  }

  private fun label(term: String): (JsonObject) -> Boolean {
    val set = Regex("""^(\S+)\s+(in|notin)\s*\((.*)\)$""").find(term)
    return when {
      set != null -> {
        val (key, op, values) = set.destructured
        val among = values.split(',').map { it.trim() }.toSet()
        val matches: (JsonObject) -> Boolean = { obj -> labelsOf(obj)[key].let { if (op == "in") it in among else it !in among } }
        matches
      }
      "!=" in term -> { obj -> labelsOf(obj)[term.substringBefore("!=").trim()] != term.substringAfter("!=").trim() }
      "=" in term -> { obj -> labelsOf(obj)[term.substringBefore("=").trim()] == term.substringAfterLast("=").trim() }
      term.startsWith("!") -> { obj -> term.removePrefix("!") !in labelsOf(obj) }
      term.isEmpty() -> { _ -> true }
      else -> { obj -> term in labelsOf(obj) }
    }
  }

  private fun labelsOf(obj: JsonObject): Map<String, String?> = ((obj["metadata"] as? JsonObject)?.get("labels") as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull } ?: emptyMap()

  /** `spec.nodeName=x`, `involvedObject.kind==Pod`, `status.phase!=Running`, joined by commas; a missing field reads as empty. */
  fun fields(selector: String): (JsonObject) -> Boolean {
    val terms = selector.split(',').filter { it.isNotBlank() }.map { term ->
      val negated = "!=" in term
      val field = term.substringBefore(if (negated) "!=" else "=").trim()
      val value = term.substringAfterLast("=").trim()
      val matches: (JsonObject) -> Boolean = { obj -> (at(obj, field) == value) != negated }
      matches
    }
    return { obj -> terms.all { it(obj) } }
  }

  private fun at(obj: JsonObject, field: String): String =
    field.split('.').fold<String, JsonElement?>(obj) { node, key -> (node as? JsonObject)?.get(key) }.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

  /** Commas outside the parentheses of a set. */
  private fun split(selector: String): List<String> {
    val out = mutableListOf<String>()
    var depth = 0
    val current = StringBuilder()
    for (c in selector) {
      when {
        c == '(' -> depth++
        c == ')' -> depth--
      }
      if (c == ',' && depth == 0) {
        out += current.toString()
        current.clear()
      } else current.append(c)
    }
    out += current.toString()
    return out
  }
}
