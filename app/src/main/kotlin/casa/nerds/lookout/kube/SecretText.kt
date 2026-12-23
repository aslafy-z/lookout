package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A Secret as a person edits it: its values as text under `stringData`, as a manifest may write
 * them, and in base64 under `data` only those that are not text. Any other object is itself.
 */
object SecretText {

  /** [obj] with the text its values hold. A value that would not come back as the same base64 stays in `data`. */
  fun open(obj: JsonObject): JsonObject {
    val data = obj["data"] as? JsonObject
    if (!ObjectEdits.secret(obj) || data == null) return obj
    val texts = data.mapNotNull { (key, value) -> textOf(value as? JsonPrimitive)?.let { key to JsonPrimitive(it) } }.toMap()
    if (texts.isEmpty()) return obj
    val bytes = data - texts.keys
    return JsonObject((if (bytes.isEmpty()) obj - "data" else obj + ("data" to JsonObject(bytes))) + ("stringData" to JsonObject(texts)))
  }

  /** [obj], a Secret as [open] gives it, as the cluster holds it. A value of `stringData` that is not a text (a bare number) is left there for the API server to refuse. */
  fun close(obj: JsonObject): JsonObject {
    val given = obj["stringData"] as? JsonObject
    if (!ObjectEdits.secret(obj) || given == null) return obj
    val (texts, others) = given.entries.partition { (it.value as? JsonPrimitive)?.isString == true }
    val data = (obj["data"] as? JsonObject).orEmpty() + texts.associate { (key, value) -> key to JsonPrimitive(ObjectEdits.encoded((value as JsonPrimitive).content)) }
    return JsonObject(
      buildMap {
        putAll(obj - "stringData")
        if (data.isNotEmpty()) put("data", JsonObject(data))
        if (others.isNotEmpty()) put("stringData", JsonObject(others.associate { it.key to it.value }))
      }
    )
  }

  private fun textOf(value: JsonPrimitive?): String? = value?.takeIf { it.isString }?.let { v -> ObjectEdits.decoded(v.content)?.takeIf { ObjectEdits.encoded(it) == v.content } }
}
