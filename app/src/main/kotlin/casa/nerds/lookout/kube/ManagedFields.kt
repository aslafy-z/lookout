package casa.nerds.lookout.kube

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** An object's `metadata.managedFields`: who wrote which field, and when each writer last wrote. */
object ManagedFields {

  /**
   * When the field at [path] was written, as far as [managedFields] tells: the time of the entry
   * that owns it, the earliest when several do. A writer's time moves with every field it
   * writes, so the field is at least that old, never younger. Null when no entry owns it.
   */
  fun since(managedFields: JsonElement?, vararg path: String): String? = times(managedFields, path).minOrNull()

  /** When a writer of the field at [path], or of one under it, last wrote. Null when no entry owns it. */
  fun last(managedFields: JsonElement?, vararg path: String): String? = times(managedFields, path).maxOrNull()

  /** The time of each entry of [managedFields] that owns the field at [path]. */
  private fun times(managedFields: JsonElement?, path: Array<out String>): List<String> =
    (managedFields as? JsonArray).orEmpty().mapNotNull { entry ->
      if (entry !is JsonObject) return@mapNotNull null
      var at = entry["fieldsV1"]
      for (key in path) at = (at as? JsonObject)?.get("f:$key") ?: return@mapNotNull null
      (entry["time"] as? JsonPrimitive)?.contentOrNull
    }

  /** Managed fields that say only that the field at [path] was written at [time]. */
  fun of(time: String, vararg path: String): JsonArray {
    val fields = path.foldRight(JsonObject(emptyMap())) { key, inner -> JsonObject(mapOf("f:$key" to inner)) }
    return JsonArray(listOf(JsonObject(mapOf("time" to JsonPrimitive(time), "fieldsV1" to fields))))
  }
}

/** What the managed fields of a node date: its cordon, at least that old, and its taints, all there since that time. Empty when they do not tell. */
data class NodeWrites(val unschedulable: String = "", val taints: String = "")

/** Reads a node's managed fields down to its [NodeWrites], and writes them back in their shape. */
internal object NodeWritesOnly : KSerializer<NodeWrites> {
  override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

  override fun deserialize(decoder: Decoder): NodeWrites {
    val fields = (decoder as JsonDecoder).decodeJsonElement()
    return NodeWrites(ManagedFields.since(fields, "spec", "unschedulable").orEmpty(), ManagedFields.last(fields, "spec", "taints").orEmpty())
  }

  override fun serialize(encoder: Encoder, value: NodeWrites) =
    (encoder as JsonEncoder).encodeJsonElement(JsonArray(listOf(value.unschedulable to "unschedulable", value.taints to "taints").filter { it.first.isNotEmpty() }.flatMap { (time, field) -> ManagedFields.of(time, "spec", field) }))
}
