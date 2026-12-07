package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * A field of `spec` that holds one plain value, as the schema of its kind describes it: what a
 * form needs to offer it with the right input. [help] is the first paragraph of the schema's
 * description, [default] what the API server sets when the field is left out.
 */
data class SchemaField(
  val name: String,
  val type: Type,
  val help: String = "",
  val choices: List<String> = emptyList(),
  val pattern: String? = null,
  val minimum: Long? = null,
  val maximum: Long? = null,
  val required: Boolean = false,
  val default: String? = null,
) {
  enum class Type {
    BOOLEAN,
    CHOICE,
    INTEGER,
    TEXT,
  }
}

/**
 * The fields of a kind worth a form of their own, read from its OpenAPI schema: the ones
 * directly under `spec` that hold a boolean, an integer, or a string (one of a list of values,
 * or free). Objects, lists and `status` are left to the YAML editor.
 */
object SchemaFields {

  /** Where the API server publishes the schemas of every kind of [group] at [version]. */
  fun openApiPath(group: String, version: String): String = if (group.isEmpty()) "/openapi/v3/api/$version" else "/openapi/v3/apis/$group/$version"

  /** The fields of [kind] in [doc], the OpenAPI v3 document of its group and version. */
  fun fromOpenApi(doc: JsonObject, group: String, version: String, kind: String): List<SchemaField> {
    val schemas = doc.obj("components")?.obj("schemas") ?: return emptyList()
    val schema =
      schemas.values.mapNotNull { it as? JsonObject }.firstOrNull { s ->
        s.list("x-kubernetes-group-version-kind").any { it is JsonObject && it.str("group").orEmpty() == group && it.str("version") == version && it.str("kind") == kind }
      } ?: return emptyList()
    return of(schema) { ref -> schemas[ref.substringAfterLast('/')] as? JsonObject }
  }

  /** The fields of the version [version] of the CustomResourceDefinition [crd]. */
  fun fromCrd(crd: JsonObject, version: String): List<SchemaField> {
    val served = crd.obj("spec")?.list("versions").orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.str("name") == version }
    return served?.obj("schema")?.obj("openAPIV3Schema")?.let { of(it) { null } }.orEmpty()
  }

  /**
   * The fields a form offers for [obj], at most [limit]: the ones [obj] sets first, then
   * switches, choices, numbers and free text, by name. [taken] names the fields an action of the
   * page already changes.
   */
  fun offered(fields: List<SchemaField>, obj: JsonObject, taken: Set<String> = emptySet(), limit: Int = LIMIT): List<SchemaField> {
    val spec = obj.obj("spec").orEmpty()
    return fields.filter { it.name !in taken }.sortedWith(compareBy<SchemaField> { it.name !in spec }.thenBy { it.type }.thenBy { it.name }).take(limit)
  }

  /** The spec fields the actions of a page change by themselves: a form for them would say the same thing twice. */
  fun taken(actions: List<WriteAction>, group: String, kind: String): Set<String> =
    actions.mapNotNullTo(mutableSetOf()) { a ->
      when (a) {
        is WriteAction.FluxSuspend, is WriteAction.CronSuspend -> "suspend"
        is WriteAction.RolloutPause -> "paused"
        is WriteAction.Cordon -> "unschedulable"
        else -> null
      }
    } + if (group == "apps" && kind in KubeWrites.SCALABLE) setOf("replicas") else emptySet()

  /** The value of [field] on [obj] as a form shows it, or null when [obj] does not set it. */
  fun value(obj: JsonObject, field: SchemaField): String? = (obj.obj("spec")?.get(field.name) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

  private fun of(schema: JsonObject, resolve: (String) -> JsonObject?): List<SchemaField> {
    val spec = schema.obj("properties")?.obj("spec")?.let { resolved(it, resolve) } ?: return emptyList()
    val required = spec.list("required").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    return spec.obj("properties").orEmpty().mapNotNull { (name, value) -> (value as? JsonObject)?.let { field(name, it, name in required) } }
  }

  /** A schema that only points to another one (`$ref`, alone or as the one item of `allOf`, as built-in kinds have it) is that other one. */
  private fun resolved(schema: JsonObject, resolve: (String) -> JsonObject?): JsonObject {
    val ref = schema.str("\$ref") ?: (schema.list("allOf").singleOrNull() as? JsonObject)?.str("\$ref") ?: return schema
    return resolve(ref) ?: schema
  }

  private fun field(name: String, schema: JsonObject, required: Boolean): SchemaField? {
    val description = schema.str("description").orEmpty()
    if (fixed(schema, description) || DEPRECATED.containsMatchIn(description)) return null
    val choices = schema.list("enum").mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    val type =
      when (schema.str("type")) {
        "boolean" -> SchemaField.Type.BOOLEAN
        "integer" -> SchemaField.Type.INTEGER
        "string" -> if (choices.isNotEmpty()) SchemaField.Type.CHOICE else if (schema.str("format") in OPAQUE) return null else SchemaField.Type.TEXT
        else -> return null
      }
    return SchemaField(
      name,
      type,
      help = help(description),
      choices = choices,
      pattern = schema.str("pattern"),
      minimum = (schema["minimum"] as? JsonPrimitive)?.longOrNull,
      maximum = (schema["maximum"] as? JsonPrimitive)?.longOrNull,
      required = required,
      default = (schema["default"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content,
    )
  }

  /** Whether the schema says the field is set once: a rule that holds it to its old value, or a description that says so. */
  private fun fixed(schema: JsonObject, description: String): Boolean =
    schema.list("x-kubernetes-validations").any { (it as? JsonObject)?.str("rule")?.replace(" ", "") == "self==oldSelf" } || IMMUTABLE.containsMatchIn(description)

  /** The first paragraph of a description, on one line, cut at [HELP_MAX]. */
  private fun help(description: String): String {
    val first = description.trim().split(Regex("\\n\\s*\\n")).first().lines().joinToString(" ") { it.trim() }
    return if (first.length <= HELP_MAX) first else first.take(HELP_MAX).substringBeforeLast(' ') + "…"
  }

  private fun JsonObject.obj(key: String) = this[key] as? JsonObject

  private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

  private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

  /** The most fields one form offers. */
  const val LIMIT = 16
  private const val HELP_MAX = 320
  private val IMMUTABLE = Regex("immutable|can ?not be (updated|changed)", RegexOption.IGNORE_CASE)
  private val DEPRECATED = Regex("^\\s*deprecated", RegexOption.IGNORE_CASE)

  /** String formats a text field does not write: bytes in base64, a time the API server stamps. */
  private val OPAQUE = setOf("byte", "date-time")
}
