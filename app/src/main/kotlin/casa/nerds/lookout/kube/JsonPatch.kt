package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One operation of a JSON Patch (RFC 6902): `test`, `add`, `replace` or `remove` at a JSON Pointer. */
data class PatchOp(val op: String, val path: String, val value: JsonElement? = null) {
  fun json(): JsonObject = buildJsonObject {
    put("op", op)
    put("path", path)
    value?.let { put("value", it) }
  }
}

/**
 * The difference between two JSON documents as a JSON Patch that touches only what differs: a
 * field of a map by its key, an item of a list by its index. Applied to the first document, it
 * gives the second.
 */
object JsonPatch {

  fun diff(from: JsonElement, to: JsonElement): List<PatchOp> = buildList { diff(emptyList(), from, to) }

  /** [keys] as a JSON Pointer (RFC 6901): `~` and `/` inside a key are written `~0` and `~1`. */
  fun pointer(keys: List<String>): String = keys.joinToString("") { "/" + it.replace("~", "~0").replace("/", "~1") }

  /** The operation that refuses the whole patch unless the value at [keys] is [value]. */
  fun test(keys: List<String>, value: JsonElement) = PatchOp("test", pointer(keys), value)

  /** The request body: a JSON array, one operation per line so it reads on a narrow screen. */
  fun body(ops: List<PatchOp>): String = ops.joinToString(",\n", prefix = "[\n", postfix = "\n]") { "  " + it.json() }

  /**
   * [ops] with every value written at, under or above one of the paths [under] (JSON Pointers
   * without their first slash) replaced by [MASK], to show a patch without what it holds.
   */
  fun masked(ops: List<PatchOp>, under: Set<String>): List<PatchOp> =
    ops.map { op -> if (op.value != null && under.any { op.path == "/$it" || op.path.startsWith("/$it/") || "/$it".startsWith(op.path + "/") }) op.copy(value = mask(op.value)) else op }

  private fun mask(value: JsonElement): JsonElement =
    when (value) {
      is JsonObject -> JsonObject(value.mapValues { mask(it.value) })
      is JsonArray -> JsonArray(value.map(::mask))
      JsonNull -> value
      is JsonPrimitive -> JsonPrimitive(MASK)
    }

  private fun MutableList<PatchOp>.diff(at: List<String>, from: JsonElement, to: JsonElement) {
    when {
      from == to -> Unit
      from is JsonObject && to is JsonObject -> {
        for (key in from.keys) if (key !in to) add(PatchOp("remove", pointer(at + key)))
        for ((key, value) in to) {
          val old = from[key]
          if (old == null) add(PatchOp("add", pointer(at + key), value)) else diff(at + key, old, value)
        }
      }
      from is JsonArray && to is JsonArray -> items(at, from, to)
      else -> add(PatchOp("replace", pointer(at), to))
    }
  }

  /**
   * A list keeps the items it starts and ends with. Between them, items are compared in place,
   * then the ones left over are removed from the last, so the indexes before them hold, or the
   * new ones are added in order.
   */
  private fun MutableList<PatchOp>.items(at: List<String>, from: JsonArray, to: JsonArray) {
    var head = 0
    while (head < from.size && head < to.size && from[head] == to[head]) head++
    var tail = 0
    while (tail < from.size - head && tail < to.size - head && from[from.size - 1 - tail] == to[to.size - 1 - tail]) tail++
    val before = from.size - head - tail
    val after = to.size - head - tail
    val both = minOf(before, after)
    for (i in 0 until both) diff(at + "${head + i}", from[head + i], to[head + i])
    for (i in before - 1 downTo both) add(PatchOp("remove", pointer(at + "${head + i}")))
    for (i in both until after) add(PatchOp("add", pointer(at + "${head + i}"), to[head + i]))
  }

  const val MASK = "••••••••"
}
