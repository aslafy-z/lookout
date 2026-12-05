package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The changes Lookout makes to nodes, each as kubectl sends it: cordon and uncordon.
 * Bodies are built here, apart from the sending, so they can be read and tested.
 */
object WorkloadWrites {

  /** What a person can do to the built-in object of [kind] in [group], given its state. */
  fun actions(group: String, kind: String, obj: JsonObject): List<WriteAction> {
    val name = obj.text("metadata", "name") ?: return emptyList()
    return when {
      group == "" && kind == "Node" -> listOf(WriteAction.Cordon(name, cordon = obj.text("spec", "unschedulable") != "true"))
      else -> emptyList()
    }
  }

  /** What `kubectl cordon` and `kubectl uncordon` change: uncordon removes the field. */
  fun cordon(cordon: Boolean): String = buildJsonObject { putJsonObject("spec") { put("unschedulable", if (cordon) JsonPrimitive(true) else JsonNull) } }.toString()

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
