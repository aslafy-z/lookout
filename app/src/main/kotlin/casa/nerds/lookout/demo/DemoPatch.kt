package casa.nerds.lookout.demo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a patch makes of an object, as the API server of the demo answers a dry run: enough of
 * the three patch types for the changes Lookout writes. A strategic merge patch merges the
 * lists of objects that have a `name` by that name (containers, their environment, volumes)
 * and replaces every other list; its directives (`$patch`, `$deleteFromPrimitiveList`) are not
 * read.
 */
internal object DemoPatch {
  const val MERGE = "application/merge-patch+json"
  const val STRATEGIC = "application/strategic-merge-patch+json"
  const val JSON_PATCH = "application/json-patch+json"

  /** [obj] after the patch [body] of [contentType]; null when the patch cannot be read or does not apply. */
  fun apply(contentType: String?, obj: JsonObject, body: String): JsonObject? {
    val patch = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return null
    val type = contentType.orEmpty().substringBefore(';').trim()
    return when {
      type == JSON_PATCH -> (patch as? JsonArray)?.let { ops -> runCatching { ops.fold<JsonElement, JsonElement>(obj) { doc, op -> operation(doc, op as JsonObject) } as? JsonObject }.getOrNull() }
      patch is JsonObject -> merged(obj, patch, byName = type == STRATEGIC)
      else -> null
    }
  }

  private fun merged(target: JsonObject, patch: JsonObject, byName: Boolean): JsonObject {
    val out = target.toMutableMap()
    for ((key, value) in patch) {
      val before = target[key]
      when {
        value is JsonNull -> out.remove(key)
        value is JsonObject -> out[key] = merged(before as? JsonObject ?: JsonObject(emptyMap()), value, byName)
        byName && value is JsonArray && before is JsonArray && named(value) && named(before) -> out[key] = mergedByName(before, value)
        else -> out[key] = value
      }
    }
    return JsonObject(out)
  }

  private fun named(list: JsonArray): Boolean = list.isNotEmpty() && list.all { (it as? JsonObject)?.get("name") is JsonPrimitive }

  /** The items of [before] each merged with the item of [patch] of its name, then the items of [patch] it did not have. */
  private fun mergedByName(before: JsonArray, patch: JsonArray): JsonArray {
    val changes = patch.map { it as JsonObject }.associateBy { name(it) }
    val kept = before.map { it as JsonObject }.map { item -> changes[name(item)]?.let { merged(item, it, byName = true) } ?: item }
    val known = before.map { name(it as JsonObject) }.toSet()
    return JsonArray(kept + changes.filterKeys { it !in known }.values)
  }

  private fun name(item: JsonObject): String? = (item["name"] as? JsonPrimitive)?.contentOrNull

  /** One operation of a JSON patch (RFC 6902): `add`, `replace`, `remove` or `test`. */
  private fun operation(doc: JsonElement, op: JsonObject): JsonElement {
    val path = (op["path"] as JsonPrimitive).content.split('/').drop(1).map { it.replace("~1", "/").replace("~0", "~") }
    val value = op["value"]
    return when ((op["op"] as JsonPrimitive).content) {
      "test" -> doc.also { check(at(doc, path) == value) }
      "remove" -> changed(doc, path) { parent, key -> removed(parent, key) }
      "add" -> changed(doc, path) { parent, key -> added(parent, key, value!!, insert = true) }
      "replace" -> changed(doc, path) { parent, key -> added(parent, key, value!!, insert = false) }
      else -> error("unsupported")
    }
  }

  private fun at(doc: JsonElement, path: List<String>): JsonElement? =
    path.fold<String, JsonElement?>(doc) { node, key -> if (node is JsonArray) node.getOrNull(key.toInt()) else (node as? JsonObject)?.get(key) }

  /** [doc] with the parent of the last key of [path] changed by [change]. */
  private fun changed(doc: JsonElement, path: List<String>, change: (JsonElement, String) -> JsonElement): JsonElement {
    if (path.size == 1) return change(doc, path.single())
    val key = path.first()
    return when (doc) {
      is JsonObject -> JsonObject(doc + (key to changed(doc.getValue(key), path.drop(1), change)))
      is JsonArray -> JsonArray(doc.mapIndexed { i, item -> if (i == key.toInt()) changed(item, path.drop(1), change) else item })
      else -> error("no such path")
    }
  }

  private fun removed(parent: JsonElement, key: String): JsonElement =
    when (parent) {
      is JsonObject -> JsonObject(parent - key.also { check(it in parent) })
      is JsonArray -> JsonArray(parent.filterIndexed { i, _ -> i != key.toInt() })
      else -> error("no such path")
    }

  private fun added(parent: JsonElement, key: String, value: JsonElement, insert: Boolean): JsonElement =
    when (parent) {
      is JsonObject -> JsonObject(parent + (key to value)).also { check(insert || key in parent) }
      is JsonArray ->
        when {
          key == "-" -> JsonArray(parent + value)
          insert -> JsonArray(parent.take(key.toInt()) + value + parent.drop(key.toInt()))
          else -> JsonArray(parent.mapIndexed { i, item -> if (i == key.toInt()) value else item })
        }
      else -> error("no such path")
    }
}
