package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A label selector of an object's spec: as the `labelSelector` parameter of a list takes it, in words, and what it picks. */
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

  /**
   * [selector] as people write it, `app=web, track in (stable, canary)`; null when it is absent or
   * picks everything. An operator not known here is shown as the object has it.
   */
  fun text(selector: JsonElement?): String? {
    val obj = selector as? JsonObject ?: return null
    val labels = (obj["matchLabels"] as? JsonObject).orEmpty().map { (k, v) -> "$k=${(v as? JsonPrimitive)?.contentOrNull.orEmpty()}" }
    val expressions =
      (obj["matchExpressions"] as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val key = (o["key"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val values = (o["values"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString()
        when (val operator = (o["operator"] as? JsonPrimitive)?.contentOrNull) {
          "In" -> "$key in ($values)"
          "NotIn" -> "$key notin ($values)"
          "Exists" -> key
          "DoesNotExist" -> "!$key"
          else -> "$key ${operator ?: "?"} ($values)"
        }
      }
    return (labels + expressions).joinToString().ifEmpty { null }
  }

  /**
   * Whether [selector] picks an object with [labels]. An empty selector picks every object, as a
   * PodDisruptionBudget of `policy/v1` reads it; an absent one or an operator not known picks none.
   */
  fun matches(selector: JsonElement?, labels: Map<String, String>): Boolean {
    val obj = selector as? JsonObject ?: return false
    val pairs = (obj["matchLabels"] as? JsonObject).orEmpty().all { (k, v) -> labels[k] == (v as? JsonPrimitive)?.contentOrNull }
    return pairs &&
      (obj["matchExpressions"] as? JsonArray).orEmpty().all { e ->
        val o = e as? JsonObject ?: return false
        val key = (o["key"] as? JsonPrimitive)?.contentOrNull ?: return false
        val values = (o["values"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        when ((o["operator"] as? JsonPrimitive)?.contentOrNull) {
          "In" -> labels[key] in values
          "NotIn" -> labels[key] !in values
          "Exists" -> key in labels
          "DoesNotExist" -> key !in labels
          else -> false
        }
      }
  }
}
