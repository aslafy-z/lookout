package casa.nerds.lookout.kube

import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.R
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigInteger
import kotlin.math.abs

/** The object on the cluster is not the one the YAML was written from any more: nothing was sent. */
class ObjectChangedException : TxtException(txt(R.string.yaml_object_changed))

/** What a YAML text gave: the object it describes, or where it stops being one. */
sealed interface YamlRead {
  data class Ok(val obj: JsonObject) : YamlRead

  /** [line] counts from 1; null when the parser does not say where it stopped. */
  data class Bad(val line: Int?, val problem: YamlProblem) : YamlRead
}

sealed interface YamlProblem {
  /** Not YAML: [message] is the parser's. */
  data class Syntax(val message: String) : YamlProblem

  /** A character YAML cannot hold: a control character, a surrogate alone or a noncharacter. */
  data class Character(val codePoint: Int) : YamlProblem

  /** The parser stopped without saying where: [message] is its own. */
  data class Unreadable(val message: String) : YamlProblem

  /** Lists or objects nest deeper than the parser goes. */
  data object TooDeep : YamlProblem

  /** The document is a list or a scalar, not the fields of an object. */
  data object NotAnObject : YamlProblem

  /** [field] (`kind`, `metadata.name`) says which object this is: it stays [expected]. */
  data class Identity(val field: String, val expected: String) : YamlProblem
}

/**
 * A whole object edited as YAML: the text an editor opens on, what a text is read back as, and
 * the patch built from it. The fields the API server owns are left out of the text and
 * of every comparison, so the status a controller writes does not count as a change.
 */
object YamlEdit {

  /** Kinds never opened as YAML: the text would show a Secret's values. */
  fun editable(group: String, kind: String): Boolean = !(group.isEmpty() && kind == "Secret")

  /** [obj] without what the API server owns: `status` and the metadata it writes itself. */
  fun clean(obj: JsonObject): JsonObject {
    val metadata = (obj["metadata"] as? JsonObject)?.let { JsonObject(it - SERVER_METADATA) }
    return JsonObject((obj - "status").mapValues { (key, value) -> if (key == "metadata" && metadata != null) metadata else value })
  }

  /** The YAML an editor opens on for [obj]. */
  fun text(obj: JsonObject): String = write(clean(obj))

  /**
   * Reads [text] as the object [base] (cleaned) edited. Server-owned fields typed or pasted in
   * are dropped, as they are from the text an editor opens on.
   */
  fun read(text: String, base: JsonObject): YamlRead =
    parse(text, { it }) { obj, line ->
      for (field in IDENTITY) {
        val keys = field.split('.')
        val expected = base.string(keys)
        if (obj.string(keys) != expected) return@parse YamlRead.Bad(line(field), YamlProblem.Identity(field, expected.orEmpty()))
      }
      YamlRead.Ok(unmasked(obj, base))
    }

  /**
   * [text] read as one object without what the API server owns, given to [ok] with the line a
   * field (`metadata.name`) is on, or the line of the closest field above it that is there; or
   * where the text stops being an object, given to [bad].
   */
  fun <T> parse(text: String, bad: (YamlRead.Bad) -> T, ok: (obj: JsonObject, line: (field: String) -> Int) -> T): T =
    try {
      parseObject(text, bad, ok)
    } catch (_: StackOverflowError) {
      bad(YamlRead.Bad(null, YamlProblem.TooDeep))
    }

  private fun <T> parseObject(text: String, bad: (YamlRead.Bad) -> T, ok: (obj: JsonObject, line: (field: String) -> Int) -> T): T {
    refused(text)?.let { (line, codePoint) -> return bad(YamlRead.Bad(line, YamlProblem.Character(codePoint))) }
    val root =
      try {
        Yaml.default.parseToYamlNode(text)
      } catch (e: YamlException) {
        return bad(YamlRead.Bad(e.line.coerceIn(1, lineCount(text)), YamlProblem.Syntax(e.message.lineSequence().first().trim().removeSuffix("."))))
      } catch (e: Exception) {
        // What the parser throws past kaml: an unsupported %YAML version, a text over its size limit.
        return bad(YamlRead.Bad(null, YamlProblem.Unreadable(e.message?.lineSequence()?.first()?.trim()?.removeSuffix(".")?.ifEmpty { null } ?: e.javaClass.name)))
      }
    if (root !is YamlMap) return bad(YamlRead.Bad(root.location.line.coerceAtLeast(1), YamlProblem.NotAnObject))
    val obj = clean(root.json(text.split('\n')) as JsonObject)
    return ok(obj) { field ->
      val keys = field.split('.')
      (keys.indices.reversed().firstNotNullOfOrNull { root.node(keys.take(it + 1)) } ?: root).location.line.coerceAtLeast(1)
    }
  }

  /**
   * The patch that turns the object into [edited], given [now], the object as the cluster holds
   * it: only the fields that differ ([ObjectEdits.change]). Refused when what can be edited of
   * [now] is not [base] any more, the object the text was written from. The patch is held to the
   * `resourceVersion` of [now], so the API server refuses it too if the object changes before
   * the request lands.
   */
  fun patch(now: JsonObject, base: JsonObject, edited: JsonObject): ObjectEdits.Patch {
    checkTxt(!ObjectEdits.secret(now)) { txt(R.string.yaml_no_secret) }
    if (clean(now) != base) throw ObjectChangedException()
    return ObjectEdits.change(now, edited)
  }

  /** What changes from [before] to [after], both as the API server gave them, as lines of the YAML the editor shows. */
  fun diff(before: JsonObject, after: JsonObject): List<DiffLine> =
    LineDiff.of(YamlWrite.text(masked(clean(before), clean(before))), YamlWrite.text(masked(clean(after), clean(before))))

  /** [obj] as the YAML [read] gives back unchanged; the credentials it may hold in clear ([InlineCredentials]) are written as a word. */
  fun write(obj: JsonObject): String = YamlWrite.text(masked(obj, obj))

  /**
   * [obj] with each credential replaced by [YamlView.HIDDEN], or by [HIDDEN_NEW] where it is not
   * what [before] holds. [read] puts the value back where that word is left as it was.
   */
  private fun masked(obj: JsonObject, before: JsonObject): JsonObject =
    InlineCredentials.replaced(obj) { path, value -> JsonPrimitive(if (value == InlineCredentials.at(before, path)) YamlView.HIDDEN else HIDDEN_NEW) }

  /** [edited] with each credential the editor showed as [YamlView.HIDDEN] and left so put back as [base] holds it. */
  private fun unmasked(edited: JsonObject, base: JsonObject): JsonObject =
    if (!InlineCredentials.holds(base)) edited
    else InlineCredentials.replaced(edited) { path, value -> if ((value as? JsonPrimitive)?.contentOrNull == YamlView.HIDDEN) InlineCredentials.at(base, path) ?: value else value }

  private const val HIDDEN_NEW = "<hidden, new value>"

  /**
   * What a scalar written without quotes is when it is not a string, as kubectl reads it (YAML
   * 1.1, by sigs.k8s.io/yaml): null, a boolean (`no` and `on` too) or a number. A text gives the
   * same object here as `kubectl apply` makes of it. A date is a string there too.
   */
  private fun typed(s: String): JsonElement? =
    when (s) {
      in NULLS -> JsonNull
      in TRUES -> JsonPrimitive(true)
      in FALSES -> JsonPrimitive(false)
      else -> number(s)?.let(KubeClient.json::parseToJsonElement)
    }

  /**
   * The number [s] is, in JSON: a whole one in base 10, 8 (`0755`, `0o755`), 16 or 2, with `_`
   * between digits, or one with a fraction or an exponent. A fraction or a number too large to be
   * exact stays as typed where JSON takes it. Null for a string.
   */
  private fun number(s: String): String? {
    val plain = if (s.startsWith('.')) s else if (s[0].isDigit() || s[0] in "+-") s.replace("_", "") else return null
    WHOLE.matchEntire(plain)?.let { m ->
      val (sign, hex, binary, octal, decimal) = m.destructured
      val digits = if (hex.isNotEmpty()) BigInteger(hex, 16) else if (binary.isNotEmpty()) BigInteger(binary, 2) else if (octal.isNotEmpty()) BigInteger(octal, 8) else BigInteger(decimal)
      val value = if (sign == "-") digits.negate() else digits
      if (value in LEAST..MOST) return value.toString()
    }
    if (!FRACTION.matches(plain)) return null
    val value = plain.toDouble()
    return when {
      value.isInfinite() -> null
      abs(value) < EXACT && value % 1.0 == 0.0 -> value.toLong().toString()
      NUMBER.matches(s) -> s
      else -> value.toString()
    }
  }

  /** The key a scalar is: a word or a number without quotes is read as one, and written back as text (`on` is `true`, `0755` is `493`). */
  private fun keyOf(key: YamlScalar, lines: List<String>): String {
    val value = if (key.quoted(lines)) null else typed(key.content)
    if (value !is JsonPrimitive || value is JsonNull) return key.content
    return if ('.' in value.content) value.content.toDouble().toString() else value.content
  }

  /** Whether the scalar starts with a quote or a block marker: a string whatever it holds. */
  private fun YamlScalar.quoted(lines: List<String>): Boolean = lines.getOrNull(location.line - 1)?.getOrNull(location.column - 1)?.let { it in "\"'|>" } == true

  /** What a tag of YAML itself makes of the scalar after it: `!!str no` is a string, `!!int "12"` a number. */
  private fun tagged(tag: String, node: YamlNode, lines: List<String>): JsonElement =
    when {
      tag !in STRING_TAGS && tag !in VALUE_TAGS -> node.json(lines)
      node is YamlScalar -> typed(node.content).takeIf { tag in VALUE_TAGS } ?: JsonPrimitive(node.content)
      node is YamlNull && tag in STRING_TAGS -> JsonPrimitive("")
      else -> node.json(lines)
    }

  private fun YamlNode.json(lines: List<String>): JsonElement =
    when (this) {
      is YamlMap -> JsonObject(entries.entries.associate { (key, value) -> keyOf(key, lines) to value.json(lines) })
      is YamlList -> JsonArray(items.map { it.json(lines) })
      is YamlNull -> JsonNull
      is YamlTaggedNode -> tagged(tag, innerNode, lines)
      is YamlScalar -> if (quoted(lines)) JsonPrimitive(content) else typed(content) ?: JsonPrimitive(content)
    }

  private fun YamlMap.node(keys: List<String>): YamlNode? {
    var current: YamlNode = this
    for (k in keys) current = (current as? YamlMap)?.entries?.entries?.firstOrNull { it.key.content == k }?.value ?: return null
    return current
  }

  private fun JsonObject.string(keys: List<String>): String? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return (current as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
  }

  private fun lineCount(text: String) = text.count { it == '\n' } + 1

  /**
   * The line and code point of the first character of [text] outside YAML's printable set
   * (YAML 1.2, 5.1): the parser throws on most of them and turns a surrogate alone into `?`.
   * Imported configs are checked with it too ([ConfigYaml.read]).
   */
  internal fun refused(text: String): Pair<Int, Int>? {
    var line = 1
    var i = 0
    while (i < text.length) {
      val c = text.codePointAt(i)
      if (c == '\n'.code) line++ else if (!printable(c)) return line to c
      i += Character.charCount(c)
    }
    return null
  }

  private fun printable(c: Int) = c == 0x9 || c == 0xA || c == 0xD || c in 0x20..0x7E || c == 0x85 || c in 0xA0..0xD7FF || c in 0xE000..0xFFFD || c in 0x10000..0x10FFFF

  private val SERVER_METADATA = setOf("managedFields", "resourceVersion", "uid", "generation", "creationTimestamp", "selfLink", "deletionTimestamp", "deletionGracePeriodSeconds")
  private val IDENTITY = listOf("apiVersion", "kind", "metadata.name", "metadata.namespace")
  private val NULLS = setOf("", "~", "null", "Null", "NULL")
  private val TRUES = setOf("true", "True", "TRUE", "yes", "Yes", "YES", "on", "On", "ON", "y", "Y")
  private val FALSES = setOf("false", "False", "FALSE", "no", "No", "NO", "off", "Off", "OFF", "n", "N")

  /** A number as JSON writes it. */
  private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?")
  private val WHOLE = Regex("([-+]?)(?:0[xX]([0-9a-fA-F]+)|0[bB]([01]+)|0[oO]?([0-7]+)|(0|[1-9][0-9]*))")
  private val FRACTION = Regex("[-+]?(\\.[0-9]+|[0-9]+(\\.[0-9]*)?)([eE][-+]?[0-9]+)?")

  /** The whole numbers an API server holds as such: from the least of a signed 64 bits to the most of an unsigned one. */
  private val LEAST = BigInteger.ONE.shiftLeft(63).negate()
  private val MOST = BigInteger.ONE.shiftLeft(64) - BigInteger.ONE

  /** Under it a double holds every whole number. */
  private const val EXACT = 9.007199254740992E15
  private const val TAGS = "tag:yaml.org,2002:"
  private val STRING_TAGS = setOf("!!str", TAGS + "str")
  private val VALUE_TAGS = listOf("int", "float", "bool", "null").flatMap { listOf("!!$it", TAGS + it) }.toSet()
}
