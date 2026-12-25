package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The text a new object of a kind starts from, built from its OpenAPI schema: the fields the
 * schema requires, all the way down. A required object holds its required fields, a required
 * list (or one that must hold items) one item built the same way, a value its default, else
 * nothing: the key is written with an empty value and a [Hint] (`<image>`, or the allowed
 * values) that the editor draws after it in gray, outside the text. Where the API server's validation needs more than the schema says (a
 * container's image, a Service's ports, a workload's selector matching its pods), [NEEDS] and
 * [VALUES] add it. Optional fields are named in a comment over `spec`, not written.
 */
object SchemaSkeleton {

  /** A value of the skeleton, with the comments written beside it. */
  sealed interface Node {
    /** An object: [fields] in order, [notes] as comment lines above them (beside `{}` when there are none). */
    data class Fields(val fields: List<Pair<String, Node>>, val notes: List<Txt> = emptyList()) : Node

    data class Items(val items: List<Node>) : Node

    /**
     * [value] as it is written, or nothing and a [hint] when the schema gives nothing to start
     * from; [note] goes after it on its line. [type] and [choices] say what a value to fill takes.
     */
    data class Value(val value: JsonPrimitive?, val hint: Hint? = null, val note: Txt? = null, val type: ValueType = ValueType.TEXT, val choices: List<JsonPrimitive> = emptyList()) : Node
  }

  /** What a value left to fill takes, with the [word] a form shows for it. */
  enum class ValueType(val word: String) {
    TEXT("string"),
    INTEGER("int"),
    NUMBER("number"),
    BOOLEAN("bool"),
    INTEGER_OR_TEXT("int | string"),
    QUANTITY("quantity"),
    CHOICE("enum"),
    /** Several texts, a comma between them. */
    LIST("a, b, …"),
    /** Anything else, as the YAML that goes under the key. */
    YAML("yaml"),
  }

  /** What a value left empty for [field] is to hold, as the editor draws it after the key: `<image>`, or the values it may take. */
  @Serializable
  data class Hint(val field: String, val text: String)

  /**
   * A skeleton: its [text], where values to fill are empty, and the [hints] of those values by
   * the line that holds each, without its trailing blanks (`      - image:`).
   */
  data class Skeleton(val text: String, val hints: Map<String, Hint>)

  /** The fields of a new [kind] but `apiVersion`, `kind` and `metadata`, from [doc], the OpenAPI v3 document of its group and version; null when [doc] does not describe it. */
  fun fromOpenApi(doc: JsonObject, group: String, version: String, kind: String): Node.Fields? {
    val schemas = doc.obj("components")?.obj("schemas") ?: return null
    val (name, schema) =
      schemas.entries.firstOrNull { (_, s) ->
        s is JsonObject && s.list("x-kubernetes-group-version-kind").any { it is JsonObject && it.str("group").orEmpty() == group && it.str("version") == version && it.str("kind") == kind }
      } ?: return null
    return Builder(group, kind) { ref -> schemas[ref.substringAfterLast('/')] as? JsonObject }.root(schema as JsonObject, name)
  }

  /** The same from the CustomResourceDefinition [crd], at [version]: for a cluster that does not serve the OpenAPI v3 document. */
  fun fromCrd(crd: JsonObject, version: String): Node.Fields? {
    val spec = crd.obj("spec") ?: return null
    val kind = spec.obj("names")?.str("kind") ?: return null
    val schema = spec.list("versions").mapNotNull { it as? JsonObject }.firstOrNull { it.str("name") == version }?.obj("schema")?.obj("openAPIV3Schema") ?: return null
    return Builder(spec.str("group").orEmpty(), kind) { null }.root(schema, null)
  }

  /**
   * The skeleton of a new object of [type] with [body]: its `apiVersion`, `kind`, a name to
   * fill unless [name] gives it, [namespace] for a namespaced kind, then [body]. [say] puts a
   * comment in words.
   */
  fun text(type: ResourceType, namespace: String?, body: Node.Fields, name: String? = null, say: (Txt) -> String): Skeleton {
    val hints = mutableListOf<Hint>()
    val written = buildString {
      val apiVersion = if (type.group.isEmpty()) type.version else "${type.group}/${type.version}"
      append("apiVersion: ").append(YamlWrite.scalar(JsonPrimitive(apiVersion))).append('\n')
      append("kind: ").append(YamlWrite.scalar(JsonPrimitive(type.kind))).append('\n')
      append("metadata:\n  name:")
      value(if (name != null) Node.Value(JsonPrimitive(name)) else Node.Value(null, Hint("name", angled("name"))), 2, say, hints)
      if (type.namespaced && namespace != null) append("  namespace: ").append(YamlWrite.scalar(JsonPrimitive(namespace))).append('\n')
      block(body, 0, say, hints)
    }
    // Each empty value was marked with the number of its hint, to know its line once the text is whole.
    val byLine = mutableMapOf<String, Hint>()
    val text =
      written.split('\n').joinToString("\n") { line ->
        val at = line.indexOf(MARK)
        if (at < 0) line
        else {
          byLine.putIfAbsent(line.substring(0, at).trimEnd(), hints[line.substring(at + 1).toInt()])
          line.substring(0, at)
        }
      }
    return Skeleton(text, byLine)
  }

  private fun angled(field: String) = "<$field>"

  private fun StringBuilder.block(node: Node.Fields, indent: Int, say: (Txt) -> String, hints: MutableList<Hint>) {
    for (note in node.notes) {
      // Wrapped so a phone shows it without scrolling sideways.
      val lines = mutableListOf("")
      for (word in say(note).split(' ')) {
        if (lines.last().isNotEmpty() && indent + 2 + lines.last().length + 1 + word.length > NOTE_WIDTH) lines += word
        else lines[lines.lastIndex] = if (lines.last().isEmpty()) word else lines.last() + " " + word
      }
      lines.forEachIndexed { i, line -> append(" ".repeat(indent)).append(if (i == 0) "# " else "#   ").append(line).append('\n') }
    }
    for ((key, value) in node.fields) {
      append(" ".repeat(indent)).append(YamlWrite.key(key)).append(':')
      value(value, indent, say, hints)
    }
  }

  private fun StringBuilder.value(node: Node, indent: Int, say: (Txt) -> String, hints: MutableList<Hint>) {
    when (node) {
      is Node.Fields ->
        if (node.fields.isEmpty()) {
          append(" {}")
          if (node.notes.isNotEmpty()) append("  # ").append(node.notes.joinToString("; ", transform = say))
          append('\n')
        } else {
          append('\n')
          block(node, indent + 2, say, hints)
        }
      is Node.Items ->
        if (node.items.isEmpty()) append(" []\n")
        else {
          append('\n')
          for (item in node.items) {
            append(" ".repeat(indent)).append('-')
            if (item is Node.Fields && item.fields.isNotEmpty()) {
              // A comment cannot open the item's first line: it goes on the lines under the dash.
              if (item.notes.isNotEmpty()) {
                append('\n')
                block(item, indent + 2, say, hints)
              } else append(' ').append(buildString { block(item, indent + 2, say, hints) }.trimStart())
            } else value(item, indent + 2, say, hints)
          }
        }
      is Node.Value -> {
        val several = node.value?.takeIf { node.hint == null && it.isString && '\n' in it.content }
        if (several != null) {
          append(YamlWrite.under(several, indent))
          return
        }
        append(' ')
        if (node.hint != null) {
          append(MARK).append(hints.size)
          hints += node.hint
        } else append(node.value?.let(YamlWrite::scalar) ?: "null")
        node.note?.takeIf { node.hint == null }?.let { append("  # ").append(say(it)) }
        append('\n')
      }
    }
  }

  /**
   * Builds the skeleton of [kind] in [group]: [resolve] finds the schema a `$ref` names, null
   * for a CRD's schema, which has none. A schema is known by its name (the last `$ref` that led
   * to it) and by its path from the root (`spec.rules[]`), which is how [NEEDS] and [VALUES]
   * name it.
   */
  private class Builder(private val group: String, private val kind: String, private val resolve: (String) -> JsonObject?) {

    fun root(schema: JsonObject, name: String?): Node.Fields {
      val properties = schema.obj("properties").orEmpty()
      val required = schema.names("required")
      val fields = mutableListOf<Pair<String, Node>>()
      for ((key, value) in properties) {
        if (key in HEADER || value !is JsonObject) continue
        val forced = key in required || key in needs(name, "")
        // A spec the schema does not require (built-in kinds) is written when it holds something.
        if (!forced && key != "spec" && structuralDefault(value) == null) continue
        val node = build(value, key, key, structuralDefault(value), name?.let(::listOf).orEmpty(), depth = 1) ?: continue
        if (!forced && node is Node.Fields && node.fields.isEmpty()) continue
        fields += key to node
      }
      val spec = fields.indexOfFirst { it.first == "spec" }
      if (spec >= 0) {
        val node = fields[spec].second
        val schemaOfSpec = (properties["spec"] as? JsonObject)?.let { resolved(it).first }
        if (node is Node.Fields && schemaOfSpec != null) fields[spec] = "spec" to node.copy(notes = node.notes + listOfNotNull(optional(schemaOfSpec, node)))
        return Node.Fields(fields)
      }
      return Node.Fields(fields, listOfNotNull(optional(schema, Node.Fields(fields), HEADER)))
    }

    /**
     * The value of [key] at [path] after [schema], starting from [given] (a default, or what
     * [VALUES] or an outer default set), or null where the schema cannot say anything.
     * [stack] holds the names of the schemas this one is inside of: one met again is a cycle.
     */
    private fun build(schema: JsonObject, key: String, path: String, given: JsonElement?, stack: List<String>, depth: Int): Node? {
      val (s, name) = resolved(schema)
      if (depth > MAX_DEPTH || (name != null && name in stack)) return given?.let { literal(it, key) } ?: Node.Fields(emptyList())
      val inner = if (name != null) stack + name else stack
      val start = merged(values(name, path), given)
      val type = s.str("type")
      return when {
        type == "array" -> items(s, key, path, start, inner, depth)
        type == "object" || (type == null && s["properties"] is JsonObject) -> fields(s, name, path, start, inner, depth)
        type == null && s["x-kubernetes-preserve-unknown-fields"] == JsonPrimitive(true) && s["x-kubernetes-int-or-string"] == null -> start?.let { literal(it, key) } ?: Node.Fields(emptyList())
        else -> value(s, name, key, start)
      }
    }

    private fun fields(s: JsonObject, name: String?, path: String, given: JsonElement?, stack: List<String>, depth: Int): Node {
      val properties = s.obj("properties").orEmpty()
      val start = given as? JsonObject
      val notes = mutableListOf<Txt>()
      val required = s.names("required").toMutableSet()
      required += needs(name, path)
      for (union in listOf("oneOf", "anyOf")) {
        val branches = s.list(union).mapNotNull { (it as? JsonObject)?.names("required")?.takeIf { r -> r.isNotEmpty() } }
        // Branches that only require fields (a CRD's structural schema): the first is written, the others named.
        if (branches.isEmpty()) continue
        if (branches.none { b -> b.any { it in start.orEmpty() } }) required += branches.first()
        notes += txt(if (union == "oneOf") R.string.skeleton_one_of else R.string.skeleton_any_of, branches.joinToString(" | ") { it.joinToString(" + ") })
      }
      val out = mutableListOf<Pair<String, Node>>()
      for ((key, value) in properties) {
        if (value !is JsonObject) continue
        val g = start?.get(key)
        val default = if (g == null && key !in required) structuralDefault(value) else null
        if (g == null && key !in required && default == null) continue
        val child = build(value, key, join(path, key), g ?: default, stack, depth + 1) ?: continue
        out += key to child
      }
      // A map, or an object that keeps unknown fields, holds what was given as it is.
      val extra = (s["additionalProperties"] as? JsonObject)
      start?.filterKeys { it !in properties }?.forEach { (key, value) ->
        out += key to (extra?.let { build(it, key, join(path, key), value, stack, depth + 1) } ?: literal(value, key))
      }
      return Node.Fields(out, notes)
    }

    private fun items(s: JsonObject, key: String, path: String, given: JsonElement?, stack: List<String>, depth: Int): Node {
      val itemSchema = s.obj("items") ?: JsonObject(emptyMap())
      val start = (given as? JsonArray)?.takeIf { it.isNotEmpty() } ?: (s["default"] as? JsonArray)?.takeIf { it.isNotEmpty() }
      val count = start?.size ?: (s.long("minItems") ?: 1).toInt().coerceIn(1, MAX_ITEMS)
      return Node.Items((0 until count).mapNotNull { i -> build(itemSchema, key, "$path[]", start?.getOrNull(i), stack, depth + 1) })
    }

    private fun value(s: JsonObject, name: String?, key: String, given: JsonElement?): Node {
      val choices = s.list("enum").mapNotNull { it as? JsonPrimitive }.filter { it !is JsonNull }
      val note = if (choices.size > 1) txt(R.string.skeleton_choices, choices.joinToString(", ") { YamlWrite.scalar(it) }) else null
      (given as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { return if (it.isString && it.content == TO_FILL) Node.Value(null, Hint(key, angled(key)), type = typeOf(s, name)) else Node.Value(it, note = note) }
      given?.let { return literal(it, key) }
      meaningful(s["default"] as? JsonPrimitive)?.let { return Node.Value(it, note = note) }
      if (choices.isNotEmpty()) return Node.Value(null, Hint(key, choices.joinToString(" | ") { YamlWrite.scalar(it) }), type = ValueType.CHOICE, choices = choices)
      return Node.Value(null, Hint(key, angled(key)), type = typeOf(s, name))
    }

    private fun typeOf(s: JsonObject, name: String?): ValueType =
      when {
        name?.endsWith(QUANTITY_SCHEMA) == true -> ValueType.QUANTITY
        s["x-kubernetes-int-or-string"] == JsonPrimitive(true) || s.str("format") == "int-or-string" -> ValueType.INTEGER_OR_TEXT
        else ->
          when (s.str("type")) {
            "integer" -> ValueType.INTEGER
            "number" -> ValueType.NUMBER
            "boolean" -> ValueType.BOOLEAN
            else -> ValueType.TEXT
          }
      }

    /** The comment naming the optional fields of [schema] that [node] leaves out, at most [OPTIONAL_SHOWN]. */
    fun optional(schema: JsonObject, node: Node.Fields, skip: Set<String> = emptySet()): Txt? {
      val written = node.fields.map { it.first }.toSet()
      val names =
        schema.obj("properties").orEmpty().filter { (key, value) ->
          key !in written && key !in skip && value is JsonObject && !DEPRECATED.containsMatchIn(value.str("description").orEmpty())
        }.keys.toList()
      if (names.isEmpty()) return null
      val shown = names.take(OPTIONAL_SHOWN).joinToString(", ") + if (names.size > OPTIONAL_SHOWN) ", …" else ""
      return txt(R.string.skeleton_optional, shown)
    }

    private fun needs(name: String?, path: String): Set<String> = name?.let { NEEDS[it] }.orEmpty() + NEEDS["$group/$kind $path"].orEmpty()

    private fun values(name: String?, path: String): JsonElement? = merged(name?.let { VALUES[it] }, VALUES["$group/$kind $path"])

    /** A schema that only points to another one (`$ref`, alone or as the one item of `allOf`) is that other one, known by its name. */
    private fun resolved(schema: JsonObject): Pair<JsonObject, String?> {
      val ref = schema.str("\$ref") ?: (schema.list("allOf").singleOrNull() as? JsonObject)?.str("\$ref") ?: return schema to null
      val target = resolve(ref) ?: return schema to null
      return target to ref.substringAfterLast('/')
    }

    /** The default of [schema] when it is an object or a list with something in it: what the API server writes anyway, shown. */
    private fun structuralDefault(schema: JsonObject): JsonElement? =
      when (val d = schema["default"]) {
        is JsonObject -> d.takeIf { it.isNotEmpty() }
        is JsonArray -> d.takeIf { it.isNotEmpty() }
        else -> null
      }
  }

  /** [element] as a part of a skeleton, as it is. */
  fun nodeOf(element: JsonElement): Node = literal(element, "")

  /** [given] written as it is, without a schema to follow. */
  private fun literal(given: JsonElement, key: String): Node =
    when (given) {
      is JsonObject -> Node.Fields(given.map { (k, v) -> k to literal(v, k) })
      is JsonArray -> Node.Items(given.map { literal(it, key) })
      is JsonPrimitive -> if (given.isString && given.content == TO_FILL) Node.Value(null, Hint(key, angled(key))) else Node.Value(given)
    }

  /** [over] laid on [under], object by object; [over] wins where both set a value. */
  private fun merged(under: JsonElement?, over: JsonElement?): JsonElement? {
    if (under == null) return over
    if (over == null) return under
    if (under !is JsonObject || over !is JsonObject) return over
    return JsonObject(under.keys.associateWith { k -> merged(under[k], over[k])!! } + over.filterKeys { it !in under })
  }

  /**
   * A default that says something: built-in schemas give `""` and `0` to fields that have no
   * real default (a container's name, a port's number), which a hint says better.
   */
  private fun meaningful(default: JsonPrimitive?): JsonPrimitive? {
    if (default == null || default is JsonNull) return null
    if (default.isString) return default.takeIf { it.content.isNotEmpty() }
    if (default.booleanOrNull != null) return default
    return default.takeIf { it.doubleOrNull != 0.0 }
  }

  private fun join(path: String, key: String) = if (path.isEmpty()) key else "$path.$key"

  private fun JsonObject.obj(key: String) = this[key] as? JsonObject

  private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

  private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

  private fun JsonObject.names(key: String): Set<String> = list(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()

  private fun obj(vararg fields: Pair<String, JsonElement>) = JsonObject(mapOf(*fields))

  private fun str(value: String) = JsonPrimitive(value)

  /** The fields written by [text] itself, and `status`, which the API server owns. */
  private val HEADER = setOf("apiVersion", "kind", "metadata", "status")

  /** The selector and the pod labels of a workload, which must match: one value to fill in both. */
  private val APP_LABELS = obj("app" to str(TO_FILL))

  /**
   * Fields the API server's validation needs that the schema does not mark required, by the
   * name of the schema (built-in kinds) or by `group/Kind path` (custom resources). Each is
   * then built as a required field.
   */
  private val NEEDS: Map<String, Set<String>> =
    mapOf(
      "io.k8s.api.core.v1.Container" to setOf("image"),
      "io.k8s.api.core.v1.PodTemplateSpec" to setOf("spec"),
      "io.k8s.api.core.v1.ServiceSpec" to setOf("ports"),
      "io.k8s.api.batch.v1.JobTemplateSpec" to setOf("spec"),
      "io.k8s.api.networking.v1.IngressSpec" to setOf("rules"),
      "io.k8s.api.networking.v1.IngressRule" to setOf("http"),
      "io.k8s.api.networking.v1.HTTPIngressPath" to setOf("path"),
      "io.k8s.api.networking.v1.IngressBackend" to setOf("service"),
      "io.k8s.api.networking.v1.IngressServiceBackend" to setOf("port"),
      "io.k8s.api.networking.v1.ServiceBackendPort" to setOf("number"),
      // A route attaches to a Gateway and sends to a backend, a Service by default, which needs a port.
      "gateway.networking.k8s.io/HTTPRoute spec" to setOf("parentRefs", "rules"),
      "gateway.networking.k8s.io/HTTPRoute spec.rules[]" to setOf("backendRefs"),
      "gateway.networking.k8s.io/HTTPRoute spec.rules[].backendRefs[]" to setOf("port"),
      "gateway.networking.k8s.io/GRPCRoute spec" to setOf("parentRefs", "rules"),
      "gateway.networking.k8s.io/GRPCRoute spec.rules[]" to setOf("backendRefs"),
      "gateway.networking.k8s.io/GRPCRoute spec.rules[].backendRefs[]" to setOf("port"),
    )

  /** Values the API server's validation needs, laid under what the schema gives, named as in [NEEDS]. */
  private val VALUES: Map<String, JsonElement> =
    mapOf(
      "io.k8s.apimachinery.pkg.apis.meta.v1.LabelSelector" to obj("matchLabels" to APP_LABELS),
      "io.k8s.api.core.v1.PodTemplateSpec" to obj("metadata" to obj("labels" to APP_LABELS)),
      // A Job's pods may not restart in place.
      "io.k8s.api.batch.v1.JobSpec" to obj("template" to obj("spec" to obj("restartPolicy" to str("Never")))),
      "io.k8s.api.core.v1.PersistentVolumeClaimSpec" to
        obj("accessModes" to JsonArray(listOf(str("ReadWriteOnce"))), "resources" to obj("requests" to obj("storage" to str(TO_FILL)))),
      // The only group there is, which the schema of Kubernetes 1.35 and earlier asks for.
      "io.k8s.api.rbac.v1.RoleRef" to obj("apiGroup" to str("rbac.authorization.k8s.io")),
    )

  /** In [VALUES], a value left to fill. */
  private const val TO_FILL = "\u0000"

  /** Marks an empty value in the text being written, followed by the number of its hint. */
  private const val MARK = '\u0001'
  private val DEPRECATED = Regex("^\\s*deprecated", RegexOption.IGNORE_CASE)
  private const val QUANTITY_SCHEMA = ".api.resource.Quantity"
  private const val MAX_DEPTH = 24
  private const val MAX_ITEMS = 3
  private const val OPTIONAL_SHOWN = 6
  private const val NOTE_WIDTH = 48
}
