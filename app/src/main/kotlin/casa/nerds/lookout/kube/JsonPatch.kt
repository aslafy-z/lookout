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
   * [ops] with every value written at or under one of the paths [under] (JSON Pointers without
   * their first slash) replaced by [MASK], in a value written above it too, to show a patch
   * without what it holds.
   */
  fun masked(ops: List<PatchOp>, under: Set<String>): List<PatchOp> =
    ops.map { op ->
      val value = op.value ?: return@map op
      if (under.any { op.path == "/$it" || op.path.startsWith("/$it/") }) op.copy(value = mask(value))
      else op.copy(value = under.filter { "/$it".startsWith(op.path + "/") }.fold(value) { held, path -> mask(held, "/$path".removePrefix(op.path + "/").split('/')) })
    }

  /** [value] with what it holds at [keys], written as in a JSON Pointer, replaced by [MASK]; unchanged where they do not lead. */
  private fun mask(value: JsonElement, keys: List<String>): JsonElement {
    if (keys.isEmpty()) return mask(value)
    val key = keys.first().replace("~1", "/").replace("~0", "~")
    return when (value) {
      is JsonObject -> value[key]?.let { JsonObject(value + (key to mask(it, keys.drop(1)))) } ?: value
      is JsonArray -> JsonArray(value.mapIndexed { i, item -> if ("$i" == key) mask(item, keys.drop(1)) else item })
      else -> value
    }
  }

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
