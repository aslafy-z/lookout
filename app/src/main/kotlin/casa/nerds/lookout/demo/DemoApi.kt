package casa.nerds.lookout.demo

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.AdmissionState
import casa.nerds.lookout.kube.AdmissionTarget
import casa.nerds.lookout.kube.admissionBackends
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
 * A Service held answers the query of a log history as VictoriaLogs does, from the lines held,
 * and the metrics store of the demo answers range queries with made-up series ([DemoMetrics]).
 * Every list is allowed. A change asked as a dry run is answered as the API server answers one,
 * with the object as the change would leave it, and nothing is kept. Every other change is
 * refused with [READ_ONLY]: nothing is ever written. While [quiet] says so, the answers are
 * those of [DemoQuiet]. With [machines] above zero the node list holds that many made-up nodes
 * more. With a [story], the answers are those of its day, and the one change of its journey is
 * played: answered as sent, and the day moves to its after ([DemoStory]). On the day of a
 * [down], no call is answered until the cluster is restored, then the quiet day's ([DemoDown]).
 * The CRDs carry the schemas of [schemas], and the OpenAPI v3 documents of the built-in groups
 * are served from it ([DemoSchemas]).
 */
class DemoApi(
  private val data: DemoData,
  private val quiet: () -> Boolean = { false },
  private val machines: () -> Int = { 0 },
  private val clock: () -> Instant = Instant::now,
  private val story: () -> DemoStory? = { null },
  private val down: () -> DemoDown? = { null },
  private val busy: () -> Boolean = { false },
  private val schemas: DemoSchemas? = null,
) {

  /** The made-up nodes that follow the demo's own, by how many were asked for ([DemoFleet]). */
  private var fleet: Pair<Int, List<JsonObject>> = 0 to emptyList()

  private fun fleet(): List<JsonObject> {
    val count = machines()
    if (fleet.first != count) fleet = count to DemoFleet.nodes(count, data.capturedAt)
    return fleet.second
  }

  /** The metrics store of the demo: its Service and the range queries asked of it. */
  private val metrics = DemoMetrics(data)

  /** By how much each object was moved when it was last read by name: a dry run of a change to it moves it as much. */
  private val readShifts = java.util.concurrent.ConcurrentHashMap<String, Duration>()

  /**
   * One answer: [stays] keeps the stream open after [body], as a watch or a followed log does,
   * until the call is left. While it is open, [more] is asked now and then for what to write
   * next, and writes nothing when it gives null.
   */
  data class Answer(val code: Int, val body: String, val contentType: String = JSON, val stays: Boolean = false, val more: (() -> String?)? = null)

  fun answer(method: String, url: HttpUrl, accept: String?, body: String?, upgrade: Boolean, contentType: String? = null): Answer {
    // On the day the API server is down, nothing listens where it was.
    if (down()?.restored == false) throw java.net.ConnectException("Connection refused")
    val path = url.pathSegments.filter { it.isNotEmpty() }
    if (method == "POST" && path == REVIEWS + "selfsubjectaccessreviews") return ok(review(body, allowed = true))
    if (method == "POST" && path == REVIEWS + "selfsubjectrulesreviews") return ok(rules(body))
    if (upgrade) return refused()
    val shift = Duration.ofSeconds(Duration.between(data.capturedAt, clock()).seconds)
    if (method != "GET") {
      return when {
        path.firstOrNull() == "api" && path.size >= 2 -> change(method, path[1], path.drop(2), url, contentType, body, shift)
        path.firstOrNull() == "apis" && path.size >= 3 -> change(method, "${path[1]}/${path[2]}", path.drop(3), url, contentType, body, shift)
        else -> refused()
      }
    }
    return when {
      path == listOf("version") -> ok(data.version)
      path.take(2) == listOf("openapi", "v3") -> schemas?.openApi("/" + path.joinToString("/"))?.let { Answer(OK, it) } ?: notFound()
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

  /** What a path under one group version names: a list, an object of it, or a subresource of one. */
  private class Target(val namespace: String?, val plural: String, val name: String?, val sub: List<String>)

  private fun target(rest: List<String>): Target? {
    // `namespaces/x/pods` is the pods of x; `namespaces/x` alone is the namespace x.
    val namespaced = rest.size >= 3 && rest[0] == "namespaces"
    val parts = if (namespaced) rest.drop(2) else rest
    return parts.firstOrNull()?.let { Target(if (namespaced) rest[1] else null, it, parts.getOrNull(1), parts.drop(2)) }
  }

  /** The objects of a list as the day has them: the story's, the quiet day's, or the capture's. */
  private fun objects(groupVersion: String, plural: String, shift: Duration): List<JsonObject>? {
    val key = "$groupVersion/$plural"
    val listed = data.list(key)?.let { held -> story()?.list(key, held, data.capturedAt, shift) ?: if (quiet() || down() != null) DemoQuiet.list(key, held, data.capturedAt) else held } ?: return null
    // The busy app is a day of its own: a story, the quiet day or the day the API is down keep theirs.
    val shown = if (busy() && story() == null && !quiet() && down() == null) DemoBusy.list(key, listed, data) else listed
    return when {
      groupVersion == "v1" && plural == "nodes" -> shown + fleet()
      groupVersion == "v1" && plural == "services" -> shown + metrics.service()
      else -> shown
    }
  }

  /** Whether the answers are those of a day when nothing else is wrong: the quiet day, or a story's. */
  private fun calm(): Boolean = quiet() || story() != null || down() != null

  /**
   * A change: a dry run is answered with the object as the change would leave it, the change a
   * story plays is answered the same way and moves its day on, and any other is refused.
   */
  private fun change(method: String, groupVersion: String, rest: List<String>, url: HttpUrl, contentType: String?, body: String?, shift: Duration): Answer {
    val target = target(rest) ?: return refused()
    val told = story()
    val dryRun = url.queryParameter("dryRun") == "All"
    val played = !dryRun && told?.plays(method, "$groupVersion/${target.plural}", target.namespace, target.name, body) == true
    if (!dryRun && !played) return refused()
    val objects = objects(groupVersion, target.plural, shift) ?: return notFound()
    val held = target.name?.let { name -> objects.firstOrNull { meta(it, "name") == name && (target.namespace == null || meta(it, "namespace") == target.namespace) } }
    val sent = body?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
    // An object that is not there is not found before any webhook is called.
    if (held != null || (method == "POST" && target.name == null)) blocked(method, groupVersion, target, held ?: sent, url, shift)?.let { return it }
    if (target.sub == SCALE && target.plural in SCALES) return scaleChange(method, held, contentType, body, shift, played)
    // Moved as the last read of the object was, so a diff of the two shows the change alone.
    val now =
      held
        ?.let { DemoData.shifted(it, readShifts["$groupVersion/${target.plural}/${target.namespace}/${target.name}"] ?: shift) as JsonObject }
        // A CRD is changed as it was read: with its schemas, or the diff of the dry run would take them out.
        ?.let { if ("$groupVersion/${target.plural}" == CRDS && schemas != null) schemas.withSchemas(it) else it }
    val left =
      when {
        method == "POST" && target.name == null -> {
          val name = sent?.let { meta(it, "name") }
          if (name != null && objects.any { meta(it, "name") == name && meta(it, "namespace") == target.namespace }) return status(CONFLICT, "${target.plural} \"$name\" already exists", "AlreadyExists")
          sent ?: return status(BAD_REQUEST, "the body of the request is not an object", "BadRequest")
        }
        now == null -> return status(NOT_FOUND, "${target.plural} \"${target.name}\" not found", "NotFound")
        // An eviction, a binding: the pod they name is all the answer says.
        method == "POST" || method == "DELETE" -> now
        method == "PUT" -> sent ?: return status(BAD_REQUEST, "the body of the request is not an object", "BadRequest")
        method == "PATCH" -> DemoPatch.apply(contentType, now, body.orEmpty()) ?: return status(UNPROCESSABLE, "the patch does not apply to ${target.plural} \"${target.name}\"", "Invalid")
        else -> return refused()
      }
    if (played) told.played(clock())
    return Answer(if (method == "POST") CREATED else OK, left.toString())
  }

  /**
   * The API server's answer to a write that a webhook failing closed catches while its Service has
   * no ready endpoint, as the demo's volume guard does in `media`: the call fails, so the write is
   * turned down, a dry run too. Null when no such webhook catches the write.
   */
  private fun blocked(method: String, groupVersion: String, target: Target, obj: JsonObject?, url: HttpUrl, shift: Duration): Answer? {
    val configs = listOf(MUTATING, VALIDATING).flatMap { objects(ADMISSION, it, shift).orEmpty() }
    if (configs.isEmpty()) return null
    val name = target.name ?: obj?.let { meta(it, "name") } ?: return null
    val namespaceLabels =
      target.namespace?.let { ns ->
        val held = objects("v1", "namespaces", shift).orEmpty().firstOrNull { meta(it, "name") == ns }
        // The API server labels every namespace with its name.
        labels(held) + ("kubernetes.io/metadata.name" to ns)
      }
    val admitted =
      AdmissionTarget(
        group = groupVersion.substringBefore('/', ""),
        version = groupVersion.substringAfter('/'),
        resource = target.plural,
        namespaced = target.namespace != null,
        namespace = target.namespace,
        name = name,
        labels = labels(obj),
        namespaceLabels = namespaceLabels,
      )
    val op = if (method == "POST" && target.name == null) AdmissionOp("CREATE") else Admission.opOf(method, url.encodedPath, admitted) ?: return null
    val checks = configs.flatMap(Admission::webhooks)
    val backends = admissionBackends(checks.mapNotNull { it.service }, objects("discovery.k8s.io/v1", "endpointslices", shift).orEmpty())
    val down = checks.firstOrNull { Admission.match(it, admitted, listOf(op)) != null && Admission.state(it, backends) == AdmissionState.BLOCKS } ?: return null
    val service = down.service ?: return null
    val call = "https://${service.name}.${service.namespace}.svc:${service.port ?: HTTPS}${service.path.orEmpty()}?timeout=${down.timeout ?: WEBHOOK_TIMEOUT}s"
    return status(INTERNAL, "Internal error occurred: failed calling webhook \"${down.name}\": failed to call webhook: Post \"$call\": no endpoints available for service \"${service.name}\"", "InternalError")
  }

  /**
   * A change to the scale of a workload: made to the workload's replicas, and answered with the
   * Scale it leaves.
   */
  private fun scaleChange(method: String, held: JsonObject?, contentType: String?, body: String?, shift: Duration, played: Boolean): Answer {
    val workload = held ?: return notFound()
    val now = scaleOf(DemoData.shifted(workload, shift) as JsonObject)
    val left =
      when (method) {
        "PATCH" -> DemoPatch.apply(contentType, now, body.orEmpty()) ?: return status(UNPROCESSABLE, "the patch does not apply to the scale of \"${meta(workload, "name")}\"", "Invalid")
        "PUT" -> body?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return status(BAD_REQUEST, "the body of the request is not an object", "BadRequest")
        else -> return status(METHOD_NOT_ALLOWED, "the server does not allow this method on the requested resource", "MethodNotAllowed")
      }
    if (played) story()?.played(clock())
    return Answer(OK, left.toString())
  }

  /** The `scale` subresource of a Deployment, StatefulSet or ReplicaSet: its replicas and the selector of its pods. */
  private fun scaleOf(workload: JsonObject): JsonObject {
    val spec = workload["spec"] as? JsonObject
    val status = workload["status"] as? JsonObject
    val selector = ((spec?.get("selector") as? JsonObject)?.get("matchLabels") as? JsonObject).orEmpty().entries.joinToString(",") { (k, v) -> "$k=${(v as? JsonPrimitive)?.contentOrNull.orEmpty()}" }
    return buildJsonObject {
      put("kind", "Scale")
      put("apiVersion", "autoscaling/v1")
      putJsonObject("metadata") {
        listOf("name", "namespace", "uid", "resourceVersion", "creationTimestamp").forEach { field -> meta(workload, field)?.let { put(field, it) } }
      }
      putJsonObject("spec") { (spec?.get("replicas") as? JsonPrimitive)?.let { put("replicas", it) } }
      putJsonObject("status") {
        put("replicas", (status?.get("replicas") as? JsonPrimitive) ?: JsonPrimitive(0))
        put("selector", selector)
      }
    }
  }

  private fun labels(obj: JsonObject?): Map<String, String> =
    ((obj?.get("metadata") as? JsonObject)?.get("labels") as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() }

  /** A path under one group version: a list, an object, or a subresource of one. */
  private fun resource(groupVersion: String, rest: List<String>, url: HttpUrl, accept: String?, shift: Duration): Answer {
    val target = target(rest) ?: return notFound()
    val namespace = target.namespace
    val plural = target.plural
    val name = target.name
    val sub = target.sub
    val objects = objects(groupVersion, plural, shift) ?: return notFound()
    if (name == null) return list(groupVersion, plural, objects, namespace, url, accept, shift)
    val obj = objects.firstOrNull { meta(it, "name") == name && (namespace == null || meta(it, "namespace") == namespace) }
    if (plural == "services" && sub.firstOrNull() == "proxy" && namespace != null) {
      val held = objects.any { meta(it, "namespace") == namespace && meta(it, "name") == name.substringBefore(':') }
      return when {
        held && sub.drop(1) == LOGSQL -> stored(url, shift)
        metrics.answers(namespace, name, sub.drop(1)) -> Answer(OK, metrics.range(url))
        else -> proxied("$namespace/$name", sub.drop(1), shift)
      }
    }
    obj ?: return status(NOT_FOUND, "$plural \"$name\" not found", "NotFound")
    if (sub.isEmpty()) readShifts["$groupVersion/$plural/$namespace/$name"] = shift
    return when {
      sub.isEmpty() && "$groupVersion/$plural" == CRDS && schemas != null -> Answer(OK, schemas.withSchemas(DemoData.shifted(obj, shift) as JsonObject).toString())
      sub.isEmpty() || sub == listOf("status") -> ok(obj, shift)
      sub == SCALE && plural in SCALES -> Answer(OK, scaleOf(DemoData.shifted(obj, shift) as JsonObject).toString())
      plural == "pods" && sub == listOf("log") -> log(obj, url, shift)
      plural == "nodes" && sub.firstOrNull() == "proxy" -> data.kubelet(name, "/" + sub.drop(1).joinToString("/"))?.let { ok(if (calm()) DemoQuiet.kubelet(it) else it, shift) } ?: notFound()
      else -> notFound()
    }
  }

  private fun list(groupVersion: String, plural: String, objects: List<JsonObject>, namespace: String?, url: HttpUrl, accept: String?, shift: Duration): Answer {
    val labels = url.queryParameter("labelSelector")?.let(Selector::labels)
    val fields = url.queryParameter("fieldSelector")?.let(Selector::fields)
    val picked = objects.filter { (namespace == null || meta(it, "namespace") == namespace) && (labels == null || labels(it)) && (fields == null || fields(it)) }
    // Nothing changes in the demo: a watch sends nothing and is not closed. On a story's day its app does change, a step at a time.
    if (url.queryParameter("watch").let { it == "1" || it == "true" }) {
      val told = story()?.takeIf { "$groupVersion/$plural" == DemoStory.APPS } ?: return Answer(OK, "", stays = true)
      var seen = told.step()
      return Answer(OK, "", stays = true) {
        val step = told.step()
        if (step == seen) null
        else {
          seen = step
          val moved = Duration.ofSeconds(Duration.between(data.capturedAt, clock()).seconds)
          objects(groupVersion, plural, moved).orEmpty().filter { (namespace == null || meta(it, "namespace") == namespace) && (labels == null || labels(it)) && (fields == null || fields(it)) }.joinToString("") { changed ->
            buildJsonObject { put("type", "MODIFIED"); put("object", DemoData.shifted(changed, moved)) }.toString() + "\n"
          }
        }
      }
    }
    val wanted = accept.orEmpty()
    if (plural == "pods" && wanted.contains("as=Table")) return ok(table(picked), shift)
    if (wanted.contains("as=PartialObjectMetadataList")) return ok(listDoc("PartialObjectMetadataList", "meta.k8s.io/v1", picked.map(::partial)), shift)
    val kind = picked.firstOrNull()?.let { (it["kind"] as? JsonPrimitive)?.contentOrNull }?.let { it + "List" } ?: "List"
    if ("$groupVersion/$plural" == CRDS && schemas != null) return Answer(OK, listDoc(kind, groupVersion, picked.map { schemas.withSchemas(DemoData.shifted(it, shift) as JsonObject) }).toString())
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
          val row = rows["${meta(pod, "namespace")}/${meta(pod, "name")}"] ?: story()?.row(pod) ?: return@forEach
          add(buildJsonObject {
            put("cells", row["cells"] ?: JsonArray(emptyList()))
            put("object", partial(pod))
          })
        }
      }
    }
  }

  /**
   * The canned lines of a container, the last `tailLines` of them or those from `sinceTime` on; a
   * followed log then stays open. Without a container, the pod's only regular container, and the
   * API server's refusal when it has several; init containers and sidecars are read by name.
   */
  private fun log(pod: JsonObject, url: HttpUrl, shift: Duration): Answer {
    val namespace = meta(pod, "namespace").orEmpty()
    val name = meta(pod, "name").orEmpty()
    val regular = containerNames(pod, "containers")
    val init = containerNames(pod, "initContainers")
    val container =
      url.queryParameter("container")
        ?: regular.singleOrNull()
        ?: return status(BAD_REQUEST, "a container name must be specified for pod $name, choose one of: ${listed(regular)}" + (if (init.isEmpty()) "" else " or one of the init containers: ${listed(init)}"), "BadRequest")
    if (container !in regular + init + containerNames(pod, "ephemeralContainers")) return status(BAD_REQUEST, "container $container is not valid for pod $name", "BadRequest")
    val previous = url.queryParameter("previous") == "true"
    val text = data.log(namespace, name, container, previous)
    if (text == null && previous) return status(BAD_REQUEST, "previous terminated container \"$container\" in pod \"$name\" not found", "BadRequest")
    var lines = DemoData.shiftedLines(text.orEmpty(), shift).lines().filter { it.isNotEmpty() }
    url.queryParameter("sinceTime")?.let { since -> runCatching { Instant.parse(since) }.getOrNull()?.let { at -> lines = lines.filter { line -> runCatching { !Instant.parse(line.substringBefore(' ')).isBefore(at) }.getOrDefault(true) } } }
    url.queryParameter("tailLines")?.toIntOrNull()?.let { lines = lines.takeLast(it) }
    val body = lines.joinToString("") { it + "\n" }
    return Answer(OK, body, contentType = "text/plain", stays = url.queryParameter("follow") == "true")
  }

  /**
   * What VictoriaLogs answers the query `LogQueries.victoriaPath` writes: the lines held of the
   * pods it names, written in [start, end), the newest `limit` of them first, one JSON object a
   * line with the fields vlagent sets.
   */
  private fun stored(url: HttpUrl, shift: Duration): Answer {
    val query = url.queryParameter("query").orEmpty()
    fun time(name: String) = url.queryParameter(name)?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val namespace = NAMESPACE_IS.find(query)?.let { unquoted(it.groupValues[1]) }
    val pod = POD_IS.find(query)
    val refused = Answer(BAD_REQUEST, "cannot parse query [$query]", contentType = "text/plain")
    if (namespace == null || pod == null) return refused
    val wanted = unquoted(pod.groupValues[2])
    val named: (String) -> Boolean =
      if (pod.groupValues[1] == "=") { name -> name == wanted } else (runCatching { Regex(wanted) }.getOrNull() ?: return refused).let { pattern -> { name -> pattern.containsMatchIn(name) } }
    val container = CONTAINER_IS.find(query)?.let { unquoted(it.groupValues[1]) }
    val start = time("start") ?: Instant.MIN
    val end = time("end") ?: Instant.MAX
    val lines =
      data
        .stored(namespace, { named(it) && (!(calm() && DemoQuiet.failing(it)) || story()?.stored(it) == true) }, container)
        .mapNotNull { stored ->
          val line = DemoData.shiftedLines(stored.line, shift)
          val at = line.substringBefore(' ')
          runCatching { Instant.parse(at) }.getOrNull()?.takeIf { !it.isBefore(start) && it.isBefore(end) }?.let { Triple(it, stored, line.substringAfter(' ', "")) }
        }
        .sortedByDescending { it.first }
        .take(url.queryParameter("limit")?.toIntOrNull() ?: Int.MAX_VALUE)
    val body =
      lines.joinToString("") { (at, stored, message) ->
        buildJsonObject {
            put("_time", at.toString())
            put("_msg", message)
            put("kubernetes.pod_namespace", namespace)
            put("kubernetes.pod_name", stored.pod)
            put("kubernetes.container_name", stored.container)
          }
          .toString() + "\n"
      }
    return Answer(OK, body, contentType = "application/stream+json")
  }

  /** What a service answered at the capture; anything else it was never asked for is not there. */
  private fun proxied(service: String, path: List<String>, shift: Duration): Answer {
    val at = "/" + path.joinToString("/")
    return data.service(service, at)?.let { ok(if (calm()) DemoQuiet.service(at, it) else it, shift) } ?: notFound()
  }

  /** The names of the containers of [field] of the pod's spec. */
  private fun containerNames(pod: JsonObject, field: String): List<String> = ((pod["spec"] as? JsonObject)?.get(field) as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("name") }.orEmpty()

  /** Container names as the API server lists them in a refusal: `[a b]`. */
  private fun listed(names: List<String>): String = names.joinToString(" ", "[", "]")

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

  private fun refused(): Answer = status(FORBIDDEN, Words.say(READ_ONLY), "Forbidden")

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
    /** What a change asked of the demo cluster gets, unless it is a dry run. */
    val READ_ONLY: Txt = txt(R.string.demo_read_only)

    private const val JSON = "application/json"
    private const val OK = 200
    private const val CREATED = 201
    private const val BAD_REQUEST = 400
    private const val FORBIDDEN = 403
    private const val NOT_FOUND = 404
    private const val CONFLICT = 409
    private const val METHOD_NOT_ALLOWED = 405
    private const val UNPROCESSABLE = 422
    private const val INTERNAL = 500
    private const val HTTPS = 443
    /** The API server's default `timeoutSeconds` of a webhook. */
    private const val WEBHOOK_TIMEOUT = 10
    private const val ADMISSION = "admissionregistration.k8s.io/v1"
    private const val MUTATING = "mutatingwebhookconfigurations"
    private const val VALIDATING = "validatingwebhookconfigurations"
    private val SCALE = listOf("scale")
    /** The kinds whose `scale` subresource the demo serves. */
    private val SCALES = setOf("deployments", "statefulsets", "replicasets")
    private const val RESOURCE_VERSION = "1"
    private const val CRDS = "apiextensions.k8s.io/v1/customresourcedefinitions"
    private val REVIEWS = listOf("apis", "authorization.k8s.io", "v1")
    private val LOGSQL = listOf("select", "logsql", "query")

    /** The filters of a LogsQL query on the fields vlagent sets, the value of each as a quoted string. */
    private const val QUOTED = """"((?:[^"\\]|\\.)*)""""
    private val NAMESPACE_IS = Regex("""kubernetes\.pod_namespace:=$QUOTED""")
    private val POD_IS = Regex("""kubernetes\.pod_name:([=~])$QUOTED""")
    private val CONTAINER_IS = Regex("""kubernetes\.container_name:=$QUOTED""")
    private val ESCAPED = Regex("""\\(.)""")

    private fun unquoted(value: String): String = ESCAPED.replace(value) { it.groupValues[1] }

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
