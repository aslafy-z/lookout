package casa.nerds.lookout.kube

import java.io.File
import java.util.Random
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What an edit as YAML rests on, over a few thousand objects drawn from a fixed seed, with the
 * values YAML is known to read as something else: the text reads back as the object, a patch
 * rebuilds the edited object, and one value changed is one operation. A failure names the round
 * and the object; the same seed draws it again.
 */
class SeededEditsTest {

  @Test
  fun anObjectWrittenAsYamlReadsBackAsItIs() {
    val r = Random(1)
    repeat(ROUNDS) { round ->
      val obj = YamlEdit.clean(r.map(4))
      assertEquals("round $round: $obj", obj, read(YamlWrite.text(obj)))
    }
  }

  @Test
  fun aPatchRebuildsTheEditedObject() {
    val r = Random(2)
    repeat(ROUNDS) { round ->
      val from = r.map(4)
      // Half of the time another object, else a few places of the same one.
      val to = if (r.nextBoolean()) r.map(4) else (0..r.nextInt(3)).fold(from) { doc, _ -> r.damaged(doc) }
      val patched = JsonPatch.diff(from, to).fold(from as JsonElement) { doc, op -> applied(doc, op) }
      assertEquals("round $round: $from to $to", to, patched)
    }
  }

  @Test
  fun oneValueChangedInARealObjectIsOneOperation() {
    val r = Random(3)
    val objects = demo()
    assertTrue("${objects.size} objects in the demo", objects.size > 100)
    repeat(ROUNDS) { round ->
      val base = objects[r.nextInt(objects.size)]
      val places = scalars(base)
      val place = places[r.nextInt(places.size)]
      val value = JsonPrimitive(r.word())
      if (at(base, place) == value) return@repeat
      val edited = read(YamlWrite.text(put(base, place, value) as JsonObject))
      assertEquals("round $round: $value at $place", listOf(PatchOp("replace", JsonPatch.pointer(place), value)), JsonPatch.diff(base, edited))
    }
  }

  private fun read(text: String): JsonObject = YamlEdit.parse(text, { throw AssertionError("$it in\n$text") }) { obj, _ -> obj }

  private fun Random.word(): String =
    when (nextInt(4)) {
      0 -> WORDS[nextInt(WORDS.size)] + WORDS[nextInt(WORDS.size)]
      1 -> List(1 + nextInt(4)) { LINES[nextInt(LINES.size)] }.joinToString("\n", postfix = if (nextBoolean()) "\n" else "")
      else -> WORDS[nextInt(WORDS.size)]
    }

  private fun Random.scalar(): JsonPrimitive =
    when (nextInt(8)) {
      0 -> JsonNull
      1 -> JsonPrimitive(nextBoolean())
      2 -> JsonPrimitive(nextInt(10_000) - 100)
      else -> JsonPrimitive(word())
    }

  private fun Random.tree(depth: Int): JsonElement =
    when {
      depth == 0 || nextInt(5) < 2 -> scalar()
      nextBoolean() -> JsonArray(List(nextInt(4)) { tree(depth - 1) })
      else -> map(depth)
    }

  private fun Random.map(depth: Int): JsonObject = JsonObject(List(nextInt(5)) { (if (nextInt(3) == 0) word() else KEYS[nextInt(KEYS.size)]) to tree(depth - 1) }.toMap())

  /** [doc] with one value of it, anywhere, replaced or taken out. */
  private fun Random.damaged(doc: JsonObject): JsonObject {
    val places = paths(doc)
    if (places.isEmpty()) return map(2)
    val place = places[nextInt(places.size)]
    return put(doc, place, if (nextInt(3) == 0) null else tree(2)) as JsonObject
  }

  private fun paths(doc: JsonElement, at: List<String> = emptyList()): List<List<String>> =
    when (doc) {
      is JsonObject -> doc.flatMap { (key, value) -> listOf(at + key) + paths(value, at + key) }
      is JsonArray -> doc.indices.flatMap { listOf(at + "$it") + paths(doc[it], at + "$it") }
      else -> emptyList()
    }

  private fun scalars(doc: JsonElement) = paths(doc).filter { at(doc, it) is JsonPrimitive }

  private fun at(doc: JsonElement, path: List<String>): JsonElement = path.fold(doc) { held, key -> if (held is JsonArray) held[key.toInt()] else (held as JsonObject).getValue(key) }

  /** [doc] with [value] at [path], or without what is there. */
  private fun put(doc: JsonElement, path: List<String>, value: JsonElement?): JsonElement {
    val key = path.first()
    fun next(held: JsonElement) = if (path.size == 1) value else put(held, path.drop(1), value)
    return when (doc) {
      is JsonObject -> next(doc.getValue(key)).let { JsonObject(if (it == null) doc - key else doc + (key to it)) }
      is JsonArray -> JsonArray(doc.flatMapIndexed { i, held -> if (i == key.toInt()) listOfNotNull(next(held)) else listOf(held) })
      else -> error("nothing under $path")
    }
  }

  /** One operation as the API server applies it (RFC 6902): what is replaced or removed must be there. */
  private fun applied(doc: JsonElement, op: PatchOp): JsonElement {
    if (op.path.isEmpty()) return op.value!!
    val path = op.path.drop(1).split('/').map { it.replace("~1", "/").replace("~0", "~") }
    if (op.op != "add") return put(doc, path, op.value.takeIf { _ -> op.op == "replace" })
    val key = path.last()
    val held = at(doc, path.dropLast(1))
    val grown = if (held is JsonArray) JsonArray(held.toMutableList().apply { add(key.toInt(), op.value!!) }) else JsonObject((held as JsonObject) + (key to op.value!!))
    return if (path.size == 1) grown else put(doc, path.dropLast(1), grown)
  }

  /** The Kubernetes objects of the demo cluster, as the editor holds them. */
  private fun demo(): List<JsonObject> {
    val found = mutableListOf<JsonObject>()
    fun walk(held: JsonElement) {
      when {
        held is JsonObject && "metadata" in held && "kind" in held && "items" !in held -> found += YamlEdit.clean(held)
        held is JsonObject -> held.values.forEach(::walk)
        held is JsonArray -> held.forEach(::walk)
      }
    }
    walk(KubeClient.json.parseToJsonElement(File("src/main/assets/demo/cluster.json").readText()))
    return found.filter { it.toString().length < 30_000 }
  }

  private companion object {
    const val ROUNDS = 3_000
    val KEYS = listOf("a", "b", "spec", "name", "containers", "image", "env", "x-y", "app.kubernetes.io/name", "data", "0", "on")
    /** Read as a null, a boolean, a number, a date or YAML's own signs when they are written without quotes. */
    val WORDS =
      ("|~|null|NULL|true|True|yes|No|on|OFF|y|N|0|-1|+1|01|0755|0o755|0x1F|0b101|1_000|_1|1_|9223372036854775808|18446744073709551616|1.0|1.|.5|-.5|1e3|1E+3|1e400|5e_7|1E_1|e1|1.2.3|.|...|---|--- a|-|- a|--flag|?|? a|:|a:|a: b|a:b|::1|#|# a|a #b|a#b|" +
          ".inf|-.INF|.NaN|12:30|190:20:30|2026-12-07|2026-12-07T06:07:46Z|<<|=|!|!!str|&a|*a|>|>-|%|@a|`a|\"|'|'a'|a\"b|{|}|[|]|{}|[]|a, b|{{ .Values.x }}|\\|C:\\x|web|nginx:1.27|a b| a|a |\ta|a\tb|é|日本|🚀: x|\u00a0|\u0085|a\u2028b|\ufeffa|\u200b|\r|a\r\nb")
        .split('|') + "|" + "|-"
    val LINES = listOf("", "a", "b: c", "- d", "# x", "  indented", " one", "\ttab", "trailing ", "trailing\t", "---", "...", "é🚀", "key: |", "a\u0085b", "x\r", "%", "  ", "\t")
  }
}
