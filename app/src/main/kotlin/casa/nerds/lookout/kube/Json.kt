package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What is under [keys], one object in the other; this itself without any, null where one is missing. */
internal fun JsonElement?.at(vararg keys: String): JsonElement? {
  var current = this
  for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
  return current
}

/** The value under [keys] as text, a number or a boolean as it is written; null for a JSON null, an object or a list. */
internal fun JsonElement?.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.contentOrNull

/** The items of the list under [keys], none where there is no list. */
internal fun JsonElement?.list(vararg keys: String): List<JsonElement> = (at(*keys) as? JsonArray).orEmpty()
