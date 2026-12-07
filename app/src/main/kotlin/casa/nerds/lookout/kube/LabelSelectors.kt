package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A label selector of an object's spec as the `labelSelector` parameter of a list takes it. */
object LabelSelectors {

  /**
   * [selector] (`matchLabels` and `matchExpressions`) as a query, `app=web,track in (stable)`.
   * Null when it narrows nothing (absent or empty) or holds an operator this code cannot write:
   * the caller then lists wider and filters what it reads.
   */
  fun query(selector: JsonElement?): String? {
    val obj = selector as? JsonObject ?: return null
    val labels = (obj["matchLabels"] as? JsonObject).orEmpty().map { (k, v) -> "$k=${(v as? JsonPrimitive)?.contentOrNull ?: return null}" }
    val expressions =
      (obj["matchExpressions"] as? JsonArray).orEmpty().map { e ->
        val o = e as? JsonObject ?: return null
        val key = (o["key"] as? JsonPrimitive)?.contentOrNull ?: return null
        val values = (o["values"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(",")
        when ((o["operator"] as? JsonPrimitive)?.contentOrNull) {
          "In" -> "$key in ($values)"
          "NotIn" -> "$key notin ($values)"
          "Exists" -> key
          "DoesNotExist" -> "!$key"
          else -> return null
        }
      }
    return (labels + expressions).joinToString(",").ifEmpty { null }
  }
}
