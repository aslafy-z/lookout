package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.math.BigDecimal
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The schema of one version of a kind, whole: its [root] and every schema a `$ref` under it
 * names ([defs], by name, as `#/components/schemas/<name>` points to it). A CRD's schema has no
 * refs; a built-in kind's is cut out of its group's OpenAPI document.
 */
@Serializable data class KindSchema(val root: JsonObject, val defs: Map<String, JsonObject> = emptyMap())

/** One version of a CustomResourceDefinition and its schema, null when the version carries none. */
data class SchemaVersion(val name: String, val served: Boolean, val storage: Boolean, val deprecated: Boolean, val schema: KindSchema?)

/** A bound a schema puts on a value: its [kind] and the bound as written (`0..100`, `≥ 1`). */
data class SchemaLimit(val kind: Kind, val text: String) {
  enum class Kind {
    RANGE,
    LENGTH,
    ITEMS,
    KEYS,
  }

  /** Whether [value] (a number, a length, a count) is within this bound. */
  fun holds(value: BigDecimal): Boolean =
    text.split(", ").all { part ->
      val sign = part.substringBefore(' ', "")
      val bounds = part.removePrefix(sign).trim().split("..").map { it.toBigDecimalOrNull() ?: return true }
      when (sign) {
        ">" -> value > bounds[0]
        "<" -> value < bounds[0]
        "≥" -> value >= bounds[0]
        "≤" -> value <= bounds[0]
        else -> value >= bounds[0] && value <= bounds.last()
      }
    }
}

/** A CEL rule of a field (`x-kubernetes-validations`) and the message it fails with. */
data class SchemaRule(val rule: String, val message: String?)

/**
 * One field of a schema, as the Schema tab lists it: its [name], its [path] from the root of the
 * object (`spec.template.spec.containers[].image`; `[]` an item of a list, `*` a value of a map),
 * its [type] as `kubectl explain` writes it (`string`, `[]Container`, `map[string]string`), and
 * what the schema says of it. [opens] when it holds fields of its own, listed by
 * [KindSchemas.children].
 */
data class SchemaEntry(
  val name: String,
  val path: String,
  val type: String,
  val description: String,
  val required: Boolean,
  val default: String? = null,
  val values: List<String> = emptyList(),
  val pattern: String? = null,
  val format: String? = null,
  val limits: List<SchemaLimit> = emptyList(),
  val hints: List<Txt> = emptyList(),
  val rules: List<SchemaRule> = emptyList(),
  /** The object whose properties are this field's own, and the steps from the field to it (`[]`, `.*`); null when it has none. */
  internal val holder: JsonObject? = null,
  internal val steps: String = "",
  /** The schema of one item of a list or one value of a map; null for any other field. */
  internal val item: JsonObject? = null,
) {
  val opens: Boolean
    get() = holder != null
}

/**
 * Reading a kind's schema field by field, as `kubectl explain` does: from a
 * CustomResourceDefinition's `openAPIV3Schema`, or from the OpenAPI v3 document of a built-in
 * kind's group, where fields point to shared schemas by `$ref`.
 */
object KindSchemas {

  /** Every version of the CustomResourceDefinition [crd], in its order, with its schema. */
  fun fromCrd(crd: JsonObject): List<SchemaVersion> =
    crd.obj("spec")?.list("versions").orEmpty().mapNotNull { v ->
      val version = v as? JsonObject ?: return@mapNotNull null
      val name = version.str("name") ?: return@mapNotNull null
      SchemaVersion(
        name,
        served = version.bool("served") == true,
        storage = version.bool("storage") == true,
        deprecated = version.bool("deprecated") == true,
        schema = version.obj("schema")?.obj("openAPIV3Schema")?.let { KindSchema(it) },
      )
    }

  /** The version a CRD's Schema tab opens on: the one stored, else the first served, else the first. */
  fun shownFirst(versions: List<SchemaVersion>): SchemaVersion? = versions.firstOrNull { it.storage } ?: versions.firstOrNull { it.served } ?: versions.firstOrNull()

  /**
   * The schema of [kind] in [group] at [version] from [index], its group's OpenAPI document,
   * with the schemas it reaches and no other; null when the document does not describe it.
   */
  fun fromOpenApi(index: OpenApiIndex, group: String, version: String, kind: String): KindSchema? {
    val describes = { name: String -> index.schema(name)?.takes(group, version, kind) == true }
    // Schemas are named after their kind (io.k8s.api.apps.v1.Deployment): those are asked first, then any that names a kind.
    val named = index.names.filter { it == kind || it.endsWith(".$kind") }
    val root = named.firstOrNull(describes) ?: index.names.filter { it !in named && index.mentions(it, GVK) }.firstOrNull(describes) ?: return null
    val defs = LinkedHashMap<String, JsonObject>()
    val waiting = ArrayDeque(listOf(root))
    while (waiting.isNotEmpty()) {
      val name = waiting.removeFirst()
      if (name in defs) continue
      val schema = index.schema(name) ?: continue
      defs[name] = schema
      refs(schema) { if (it !in defs) waiting.addLast(it) }
    }
    return KindSchema(defs.getValue(root), defs)
  }

  private fun JsonObject.takes(group: String, version: String, kind: String): Boolean =
    list(GVK).any { it is JsonObject && it.str("group").orEmpty() == group && it.str("version") == version && it.str("kind") == kind }

  private fun refs(element: JsonElement, found: (String) -> Unit) {
    when (element) {
      is JsonObject -> {
        element.str(REF)?.let { found(refName(it)) }
        element.values.forEach { refs(it, found) }
      }
      is JsonArray -> element.forEach { refs(it, found) }
      else -> Unit
    }
  }

  /** The fields at the root of the object: `apiVersion`, `kind`, `metadata`, `spec`, `status` and the like. */
  fun fields(schema: KindSchema): List<SchemaEntry> = of(schema, resolved(schema.root, schema), "")

  /** The fields of [entry], one level down; none when it holds no fields of its own. */
  fun children(schema: KindSchema, entry: SchemaEntry): List<SchemaEntry> = entry.holder?.let { of(schema, it, entry.path + entry.steps) }.orEmpty()

  /** One item of the list, or one value of the map, that [entry] is, under its name; null for any other field. */
  fun item(schema: KindSchema, entry: SchemaEntry): SchemaEntry? = entry.item?.let { entry(schema, entry.name, entry.path, it, required = true) }

  private fun of(schema: KindSchema, holder: JsonObject, prefix: String): List<SchemaEntry> {
    val required = holder.list("required").mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
    return holder.obj("properties").orEmpty().mapNotNull { (name, value) -> (value as? JsonObject)?.let { entry(schema, name, if (prefix.isEmpty()) name else "$prefix.$name", it, name in required) } }
  }

  private fun entry(schema: KindSchema, name: String, path: String, raw: JsonObject, required: Boolean): SchemaEntry {
    val node = resolved(raw, schema)
    val (holder, steps) = holder(node, schema)
    return SchemaEntry(
      name = name,
      path = path,
      type = type(raw, schema),
      description = node.str("description").orEmpty().trim(),
      required = required,
      default = node["default"]?.let(::defaultText),
      values = node.list("enum").map { if (it is JsonPrimitive && it !is JsonNull) it.content else it.toString() }.ifEmpty { described(node) },
      pattern = node.str("pattern"),
      format = node.str("format")?.takeIf { it != INT_OR_STRING },
      limits = limits(node),
      hints = hints(node),
      rules = node.list("x-kubernetes-validations").mapNotNull { r -> (r as? JsonObject)?.str("rule")?.let { SchemaRule(it, r.str("message")) } },
      holder = holder,
      steps = steps,
      item = node.obj("items") ?: node["additionalProperties"] as? JsonObject,
    )
  }

  /** The values a built-in kind's schema gives in the words of a field only: ``- `"Always"` means…`` under "Possible enum values". */
  private fun described(node: JsonObject): List<String> =
    if (node.str("type") != "string") emptyList() else node.str("description").orEmpty().substringAfter("Possible enum values:", "").let { ENUM_LINE.findAll(it).map { m -> m.groupValues[1] }.toList() }

  /**
   * A schema that points to another one (`$ref`, alone or as the one item of `allOf`, as
   * built-in kinds have it) is that other one, with what the pointing schema says of the field
   * itself (its description, its default) over it.
   */
  private fun resolved(raw: JsonObject, schema: KindSchema): JsonObject {
    var node = raw
    repeat(MAX_REFS) {
      val ref = refOf(node) ?: return node
      val target = schema.defs[ref] ?: return node
      node = JsonObject(target + node.filterKeys { it != REF && it != "allOf" })
    }
    return node
  }

  private fun refOf(node: JsonObject): String? = (node.str(REF) ?: (node.list("allOf").singleOrNull() as? JsonObject)?.str(REF))?.let(::refName)

  private fun refName(ref: String): String = ref.substringAfterLast('/')

  /**
   * The object holding the fields under [node] and the steps to it: [node] itself when it has
   * properties, else the items of a list (`[]`) or the values of a map (`.*`), as deep as they go.
   */
  private fun holder(node: JsonObject, schema: KindSchema): Pair<JsonObject?, String> {
    var at = node
    var steps = ""
    repeat(MAX_STEPS) {
      if (at.obj("properties")?.isNotEmpty() == true) return at to steps
      val items = at.obj("items")
      val values = at["additionalProperties"] as? JsonObject
      when {
        items != null -> {
          steps += "[]"
          at = resolved(items, schema)
        }
        values != null -> {
          steps += ".*"
          at = resolved(values, schema)
        }
        else -> return null to ""
      }
    }
    return null to ""
  }

  /** The type of a field as `kubectl explain` writes it: the name of the schema it points to, else built from its `type`. */
  fun type(raw: JsonObject, schema: KindSchema): String {
    refOf(raw)?.let { return it.substringAfterLast('.') }
    if (raw.bool("x-kubernetes-int-or-string") == true || raw.str("format") == INT_OR_STRING) return INT_OR_STRING
    return when (raw.str("type")) {
      "array" -> "[]" + (raw.obj("items")?.let { type(it, schema) } ?: ANY)
      "object" ->
        when (val values = raw["additionalProperties"]) {
          is JsonObject -> "map[string]" + type(values, schema)
          is JsonPrimitive -> if (values.booleanOrNull == true) "map[string]$ANY" else OBJECT
          else -> OBJECT
        }
      null -> if (raw.bool("x-kubernetes-preserve-unknown-fields") == true || raw.obj("properties") != null) OBJECT else ANY
      else -> raw.str("type") ?: ANY
    }
  }

  /** A default as written in YAML for a value, as compact JSON for an object or a list; an empty object or list says nothing. */
  private fun defaultText(value: JsonElement): String? =
    when (value) {
      is JsonNull -> null
      is JsonPrimitive -> value.content
      is JsonObject -> value.takeIf { it.isNotEmpty() }?.toString()
      is JsonArray -> value.takeIf { it.isNotEmpty() }?.toString()
    }

  private fun limits(node: JsonObject): List<SchemaLimit> =
    listOfNotNull(
      bounds(node.num("minimum"), node.num("maximum"), node.bool("exclusiveMinimum") == true, node.bool("exclusiveMaximum") == true)?.let { SchemaLimit(SchemaLimit.Kind.RANGE, it) },
      bounds(node.num("minLength"), node.num("maxLength"))?.let { SchemaLimit(SchemaLimit.Kind.LENGTH, it) },
      bounds(node.num("minItems"), node.num("maxItems"))?.let { SchemaLimit(SchemaLimit.Kind.ITEMS, it) },
      bounds(node.num("minProperties"), node.num("maxProperties"))?.let { SchemaLimit(SchemaLimit.Kind.KEYS, it) },
    )

  /** `1..63` with both bounds, `≥ 1` or `≤ 63` with one (`>` and `<` when it is left out). */
  private fun bounds(min: String?, max: String?, minOut: Boolean = false, maxOut: Boolean = false): String? =
    when {
      min != null && max != null && !minOut && !maxOut -> "$min..$max"
      min != null && max != null -> "${if (minOut) ">" else "≥"} $min, ${if (maxOut) "<" else "≤"} $max"
      min != null -> "${if (minOut) ">" else "≥"} $min"
      max != null -> "${if (maxOut) "<" else "≤"} $max"
      else -> null
    }

  /** What the `x-kubernetes-*` extensions of a field tell, in words; an extension Lookout does not know is named with its value. */
  private fun hints(node: JsonObject): List<Txt> {
    val out = mutableListOf<Txt>()
    if (node.bool("nullable") == true) out += txt(R.string.schema_hint_nullable)
    if (node.bool("x-kubernetes-int-or-string") == true || node.str("format") == INT_OR_STRING) out += txt(R.string.schema_hint_int_or_string)
    if (node.bool("x-kubernetes-preserve-unknown-fields") == true) out += txt(R.string.schema_hint_unknown_fields)
    if (node.bool("x-kubernetes-embedded-resource") == true) out += txt(R.string.schema_hint_embedded)
    val keys = node.list("x-kubernetes-list-map-keys").mapNotNull { (it as? JsonPrimitive)?.content }
    when (node.str("x-kubernetes-list-type")) {
      "map" -> out += if (keys.isEmpty()) txt(R.string.schema_hint_list_map_any) else txt(R.string.schema_hint_list_map, raw(keys.joinToString(", ")))
      "set" -> out += txt(R.string.schema_hint_list_set)
      "atomic" -> out += txt(R.string.schema_hint_atomic)
    }
    when (node.str("x-kubernetes-map-type")) {
      "atomic" -> out += txt(R.string.schema_hint_atomic)
      "granular" -> out += txt(R.string.schema_hint_map_granular)
    }
    val strategy = node.str("x-kubernetes-patch-strategy")?.split(',')?.map { it.trim() }.orEmpty()
    val mergeKey = node.str("x-kubernetes-patch-merge-key")
    // A list keyed by the same field as the strategic merge patch merges it says it once.
    if ("merge" in strategy && mergeKey != null && keys != listOf(mergeKey)) out += txt(R.string.schema_hint_patch_merge, raw(mergeKey))
    if ("retainKeys" in strategy) out += txt(R.string.schema_hint_retain_keys)
    if ("replace" in strategy) out += txt(R.string.schema_hint_patch_replace)
    node.keys.filter { it.startsWith("x-kubernetes-") && it !in KNOWN }.forEach { key ->
      val value = node.getValue(key)
      out += txt(R.string.schema_hint_other, raw(key), raw(if (value is JsonPrimitive) value.content else value.toString()))
    }
    return out
  }

  /**
   * The paths of the fields to unfold to show the field [path] names, from the root down, the
   * field itself last; as far as the schema goes when the rest names nothing. [path] is written
   * as the Schema tab copies it (`spec.template.spec.containers[].image`) or as `kubectl
   * explain` takes it, without the steps into lists and maps (`spec.template.spec.containers.image`).
   */
  fun locate(schema: KindSchema, path: String): List<String> {
    val tokens = path.trim().split('.').filter { it.isNotEmpty() }
    val out = mutableListOf<String>()
    var level = fields(schema)
    var i = 0
    while (i < tokens.size) {
      val token = tokens[i].replace("[]", "")
      val entry = level.firstOrNull { it.name == token } ?: break
      out += entry.path
      i++
      // A map's key is any name: the token after a map is its key, unless the path ends on it.
      repeat(entry.steps.split(".*").size - 1) { if (i < tokens.size && (tokens[i] == "*" || i < tokens.size - 1)) i++ }
      level = children(schema, entry)
    }
    return out
  }

  /**
   * The field the [keys] of a YAML text lead to ([YamlPath.at]): `spec`, `template`, `spec`,
   * `containers`, `image` is the image of a container. The key after a map is its own name, and
   * keys under a field the schema says nothing inside of (labels, a free-form object) are that
   * field. Null when a key names no field of the schema, or [keys] is empty.
   */
  fun at(schema: KindSchema, keys: List<String>): SchemaEntry? {
    var level = fields(schema)
    var found: SchemaEntry? = null
    var i = 0
    while (i < keys.size) {
      val entry = level.firstOrNull { it.name == keys[i] } ?: return null
      i++
      repeat(entry.steps.split(".*").size - 1) { if (i < keys.size) i++ }
      found = entry
      if (entry.holder == null) return entry
      level = children(schema, entry)
    }
    return found
  }

  private fun JsonObject.obj(key: String) = this[key] as? JsonObject

  private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

  private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

  private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

  private fun JsonObject.num(key: String) = (this[key] as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.content

  private val ENUM_LINE = Regex("- `\"([^\"`]*)\"`")
  private const val REF = "\$ref"
  private const val GVK = "x-kubernetes-group-version-kind"
  private const val INT_OR_STRING = "int-or-string"
  private const val OBJECT = "Object"
  private const val ANY = "any"

  /** Refs followed from one field: shared schemas point to each other in loops (JSONSchemaProps). */
  private const val MAX_REFS = 8
  private const val MAX_STEPS = 6

  /** The extensions [hints] words, or that say nothing of a field (where a kind's schema stands, an action of a path). */
  private val KNOWN =
    setOf(
      "x-kubernetes-int-or-string",
      "x-kubernetes-preserve-unknown-fields",
      "x-kubernetes-embedded-resource",
      "x-kubernetes-list-type",
      "x-kubernetes-list-map-keys",
      "x-kubernetes-map-type",
      "x-kubernetes-patch-strategy",
      "x-kubernetes-patch-merge-key",
      "x-kubernetes-validations",
      GVK,
      "x-kubernetes-action",
    )
}
