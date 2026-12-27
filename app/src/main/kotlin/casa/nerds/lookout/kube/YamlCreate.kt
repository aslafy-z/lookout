package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Logins
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One document of a YAML text, and the line of the whole text it starts on, counted from 1. */
data class YamlDoc(val line: Int, val text: String)

/**
 * An object a document asks to create: its [document] (counted from 1, each object of a `kind:
 * List` as a document of its own) and the [line] that document starts on, where the kind is served ([type], in the version the document names),
 * the collection it is sent to ([path]) and the body ([obj]). [name] is the `generateName` when
 * the document has no name ([generated]); [namespace] is null for a kind of the whole cluster.
 */
data class NewObject(val document: Int, val line: Int, val type: ResourceType, val namespace: String?, val name: String, val generated: Boolean, val path: String, val obj: JsonObject)

/** Why a document cannot be created. */
sealed interface CreateProblem {
  /** Not YAML, or not the fields of an object. */
  data class Yaml(val problem: YamlProblem) : CreateProblem

  /** [field] (`apiVersion`, `kind`, `metadata.name`) is not there. */
  data class Missing(val field: String) : CreateProblem

  /** [field] is there without the quotes that make it text: YAML reads `no` as a boolean and `123` as a number. */
  data class NotText(val field: String) : CreateProblem

  /** The cluster serves no [kind] in the group of [apiVersion]. */
  data class UnknownKind(val apiVersion: String, val kind: String) : CreateProblem

  /** The document names the same object as [document], an earlier one. */
  data class Twice(val document: Int) : CreateProblem
}

/** What a YAML text to create gave: every object, in order, or the first document that is not one, and the line where. */
sealed interface CreateRead {
  data class Ok(val objects: List<NewObject>) : CreateRead

  /** [line] counts from 1; null when the parser does not say where. */
  data class Bad(val line: Int?, val document: Int, val problem: CreateProblem) : CreateRead
}

/**
 * Objects created from YAML, one or several documents: how a text splits into documents, where
 * each one is sent and with which body, and the text a new object starts from (a skeleton of a
 * kind, or a copy of an object without what the cluster wrote on it).
 */
object YamlCreate {

  /** The documents of [text], split on `---` and `...` at the start of a line. Documents with nothing but blanks and comments are left out. */
  fun split(text: String): List<YamlDoc> {
    val lines = text.split('\n').toMutableList()
    val docs = mutableListOf<YamlDoc>()
    var start = 0
    fun close(end: Int) {
      val body = lines.subList(start, end)
      if (body.any { it.trim().let { t -> t.isNotEmpty() && !t.startsWith("#") } }) docs += YamlDoc(start + 1, body.joinToString("\n"))
    }
    for (i in lines.indices) {
      val line = lines[i].trimEnd('\r')
      val marker = line.take(3)
      if ((marker == "---" || marker == "...") && (line.length == 3 || line[3] == ' ' || line[3] == '\t')) {
        close(i)
        val rest = line.drop(3).trim()
        // What follows `---` on its line is the start of the next document, unless it is a comment.
        if (marker == "---" && rest.isNotEmpty() && !rest.startsWith("#")) {
          lines[i] = "   " + line.drop(3)
          start = i
        } else {
          start = i + 1
        }
      }
    }
    close(lines.size)
    return docs
  }

  /**
   * Every object [text] asks to create. A kind is looked up by its group among Lookout's own
   * kinds, then in [catalog]; a namespaced object without a namespace goes to [namespace], and
   * its body says so. A kind of the whole cluster loses a namespace written on it, as kubectl
   * drops it. A `kind: List`, what kubectl prints for several objects, gives each of its items.
   * [base] is the object the text makes again ([duplicate]), empty for a text of new objects: the
   * words of the text that stand for its credentials and logins take their values back.
   */
  fun read(text: String, catalog: ApiCatalog?, namespace: String, base: JsonObject = JsonObject(emptyMap())): CreateRead {
    val made = mutableListOf<NewObject>()
    val seen = mutableMapOf<List<String?>, Int>()
    for (doc in split(text)) {
      val at = doc.line - 1
      val problem: CreateRead.Bad? =
        YamlEdit.parse(doc.text, { CreateRead.Bad(it.line?.plus(at), made.size + 1, CreateProblem.Yaml(it.problem)) }) { obj, line ->
          val items = listed(obj) ?: return@parse one(obj, base, doc.line, { line(it) + at }, catalog, namespace, made, seen)
          items.withIndex().firstNotNullOfOrNull { (i, item) ->
            val from = line("items.$i") + at
            if (item !is JsonObject) CreateRead.Bad(from, made.size + 1, CreateProblem.Yaml(YamlProblem.NotAnObject))
            else one(YamlEdit.clean(item), base, from, { line("items.$i.$it") + at }, catalog, namespace, made, seen)
          }
        }
      if (problem != null) return problem
    }
    return CreateRead.Ok(made)
  }

  /** The objects of [obj] when it is a `kind: List`, else null. */
  private fun listed(obj: JsonObject): List<JsonElement>? = if (obj.text("kind") == "List" && obj.text("apiVersion") == "v1") (obj["items"] as? JsonArray).orEmpty() else null

  /** Adds the object [typed] asks for to [made], or tells why it is none; it starts on line [start], and [line] gives the one of a field. */
  private fun one(typed: JsonObject, base: JsonObject, start: Int, line: (String) -> Int, catalog: ApiCatalog?, namespace: String, made: MutableList<NewObject>, seen: MutableMap<List<String?>, Int>): CreateRead.Bad? {
    val obj = if (base.isNotEmpty() && typed.text("kind") == base.text("kind")) YamlEdit.unmasked(typed, base) else typed
    val document = made.size + 1
    fun bad(field: String, problem: CreateProblem) = CreateRead.Bad(line(field), document, problem)
    val metadata = obj["metadata"] as? JsonObject
    // Told before what is missing: the API server takes text only there, and a namespace left aside would send the object to another one.
    val notText = listOf("apiVersion", "kind").filter { obj.notText(it) } + listOf("name", "generateName", "namespace").filter { metadata?.notText(it) == true }.map { "metadata.$it" }
    notText.firstOrNull()?.let { return bad(it, CreateProblem.NotText(it)) }
    val apiVersion = obj.text("apiVersion") ?: return bad("apiVersion", CreateProblem.Missing("apiVersion"))
    val kind = obj.text("kind") ?: return bad("kind", CreateProblem.Missing("kind"))
    val name = metadata?.text("name")
    val generateName = metadata?.text("generateName")
    if (name == null && generateName == null) return bad("metadata.name", CreateProblem.Missing("metadata.name"))
    val group = apiVersion.substringBeforeLast('/', "")
    val version = apiVersion.substringAfterLast('/')
    val served = ResourceTypes.forKind(kind)?.takeIf { it.group == group } ?: catalog?.find(kind, group)?.type ?: return bad("kind", CreateProblem.UnknownKind(apiVersion, kind))
    val type = served.copy(version = version)
    val ns = if (type.namespaced) metadata.text("namespace") ?: namespace else null
    if (name != null) {
      val key = listOf(group, kind, ns, name)
      seen[key]?.let { first -> return bad("metadata.name", CreateProblem.Twice(first)) }
      seen[key] = document
    }
    InlineCredentials.onlyWord(obj, base)?.let { return bad(it.joinToString("."), CreateProblem.Yaml(YamlProblem.Hidden)) }
    val meta = JsonObject(if (ns == null) metadata - "namespace" else metadata + ("namespace" to JsonPrimitive(ns)))
    made += NewObject(document, start, type, ns, name ?: generateName!!, name == null, collection(type, ns), YamlView.withoutHiddenApplied(JsonObject(obj + ("metadata" to meta))))
    return null
  }

  /** Where objects of [type] are created: its collection, in [namespace] for a namespaced kind. */
  fun collection(type: ResourceType, namespace: String?): String {
    val prefix = if (type.group.isEmpty()) "/api/${type.version}" else "/apis/${type.group}/${type.version}"
    return if (type.namespaced && namespace != null) "$prefix/namespaces/$namespace/${type.plural}" else "$prefix/${type.plural}"
  }

  /** The body of the request that creates [obj]: JSON, indented so the request shown reads as it is sent. */
  fun body(obj: JsonObject): String = PRETTY.encodeToString(JsonObject.serializer(), obj)

  /**
   * [body] as the confirmation shows it: a Secret's values, the credentials other kinds may hold
   * in clear ([InlineCredentials]), and the copy of them `kubectl apply` may keep in an
   * annotation, replaced by a word; so is the login of an address.
   */
  fun shown(obj: JsonObject): String = Logins.hidden(masked(obj))

  private fun masked(obj: JsonObject): String {
    if (InlineCredentials.holds(obj)) return body(ChartValues.masked(InlineCredentials.replaced(obj) { _, _ -> JsonPrimitive(JsonPatch.MASK) }, JsonPatch.MASK) as JsonObject)
    if (!ObjectEdits.secret(obj)) return body(obj)
    val hidden = YamlView.withoutApplied(obj).mapValues { (key, value) -> if (key in SECRET_VALUES && value is JsonObject) JsonObject(value.mapValues { JsonPrimitive(JsonPatch.MASK) }) else value }
    return body(JsonObject(hidden))
  }

  /**
   * [obj] as a new object to create: without what the API server wrote ([YamlEdit.clean]), its
   * owners, and what a controller set that would tie the copy to the original (a Service's
   * addresses and node ports, the volume a claim is bound to, the node a pod runs on, the
   * selector and labels a Job was given, the hash labels a pod got from its workload). A Service
   * without an address (headless) stays so. Named `<name>-copy`, so a dry run in the same
   * namespace passes; a name made from `generateName` is left for the API server to make again.
   * The credentials it holds in clear ([InlineCredentials.without]) are left out, for the person to
   * set, as are the login of an address, the value of a name and the credentials of the values of
   * a chart: the editor writes a word for those, which no creation takes.
   *
   * [again] is for an object that left the cluster: it takes back its own name, a generated one
   * too, and its credentials, which may be nowhere else ([read]).
   */
  fun duplicate(obj: JsonObject, again: Boolean = false): JsonObject {
    val clean = YamlEdit.clean(obj)
    val kind = clean.text("kind")
    val core = clean.text("apiVersion") == "v1"
    val job = clean.text("apiVersion") == "batch/v1" && kind == "Job"
    val metadata = clean["metadata"] as? JsonObject ?: JsonObject(emptyMap())
    val generated = !again && metadata.text("generateName") != null
    val dropLabels = (if (job) JOB_LABELS else emptySet()) + (if (core && kind == "Pod") POD_LABELS else emptySet())
    val meta =
      metadata
        .filterKeys { it != "ownerReferences" && !(generated && it == "name") && !(again && it == "generateName") }
        .mapValues { (key, value) ->
          when (key) {
            "name" -> if (again) value else JsonPrimitive("${metadata.text("name")}-copy")
            "finalizers" -> (value as? JsonArray)?.filter { (it as? JsonPrimitive)?.contentOrNull !in DELETE_FINALIZERS }?.let(::JsonArray) ?: value
            "annotations" -> (value as? JsonObject)?.filterKeys { a -> COPIED_ANNOTATIONS.none { a == it || a.startsWith(it) } }?.let(::JsonObject) ?: value
            "labels" -> (value as? JsonObject)?.filterKeys { it !in dropLabels }?.let(::JsonObject) ?: value
            else -> value
          }
        }
        .filterValues { (it !is JsonObject || it.isNotEmpty()) && (it !is JsonArray || it.isNotEmpty()) }
    val spec = (clean["spec"] as? JsonObject)?.let { spec ->
      when {
        core && kind == "Service" ->
          JsonObject(
            (spec - (if (spec.text("clusterIP") == "None") emptySet() else setOf("clusterIP", "clusterIPs")) - "healthCheckNodePort").mapValues { (key, value) ->
              if (key == "ports" && value is JsonArray) JsonArray(value.map { port -> (port as? JsonObject)?.let { JsonObject(it - "nodePort") } ?: port }) else value
            }
          )
        core && kind == "PersistentVolumeClaim" -> JsonObject(spec - "volumeName")
        core && kind == "Pod" -> JsonObject(spec - "nodeName")
        job && (spec["manualSelector"] as? JsonPrimitive)?.contentOrNull != "true" ->
          JsonObject(
            (spec - "selector").mapValues { (key, value) ->
              if (key == "template" && value is JsonObject) value.withLabels { it - JOB_LABELS } else value
            }
          )
        else -> spec
      }
    }
    val made = JsonObject(clean.mapValues { (key, value) -> if (key == "metadata") JsonObject(meta) else if (key == "spec" && spec != null) spec else value })
    // A credential held in clear is not copied: the copy would carry it.
    return if (again) made else InlineCredentials.without(made)
  }

  /** The text a new object of [type] starts from: its kind and an empty name, in [namespace] for a namespaced kind. Empty without a kind. */
  fun skeleton(type: ResourceType?, namespace: String?): String {
    if (type == null) return ""
    val apiVersion = if (type.group.isEmpty()) type.version else "${type.group}/${type.version}"
    return buildString {
      append("apiVersion: $apiVersion\nkind: ${type.kind}\nmetadata:\n  name: \n")
      if (type.namespaced && namespace != null) append("  namespace: $namespace\n")
    }
  }

  private fun JsonObject.withLabels(change: (Map<String, JsonElement>) -> Map<String, JsonElement>): JsonObject {
    val metadata = this["metadata"] as? JsonObject ?: return this
    val labels = metadata["labels"] as? JsonObject ?: return this
    val kept = change(labels)
    val meta = if (kept.isEmpty()) metadata - "labels" else metadata + ("labels" to JsonObject(kept))
    return JsonObject(this + ("metadata" to JsonObject(meta)))
  }

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }

  private fun JsonObject.notText(key: String): Boolean = this[key].let { it != null && it !is JsonNull && (it as? JsonPrimitive)?.isString != true }

  @OptIn(ExperimentalSerializationApi::class)
  private val PRETTY = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
  }

  private val SECRET_VALUES = setOf("data", "stringData")

  /** Annotations, by name or prefix, that the API server or a controller wrote about the original. */
  private val COPIED_ANNOTATIONS = listOf(YamlView.LAST_APPLIED, "deployment.kubernetes.io/", "pv.kubernetes.io/", "volume.kubernetes.io/", "volume.beta.kubernetes.io/")

  /** The labels the Job controller puts on a Job and its pods, from the Job's UID. */
  private val JOB_LABELS = setOf("controller-uid", "job-name", "batch.kubernetes.io/controller-uid", "batch.kubernetes.io/job-name")

  /** The finalizers the API server adds for the time of a delete. */
  private val DELETE_FINALIZERS = setOf("foregroundDeletion", "orphan")

  /** The labels a workload's controller puts on its pods, which its selector would find on a copy. */
  private val POD_LABELS = setOf("pod-template-hash", "controller-revision-hash", "statefulset.kubernetes.io/pod-name", "apps.kubernetes.io/pod-index")
}
