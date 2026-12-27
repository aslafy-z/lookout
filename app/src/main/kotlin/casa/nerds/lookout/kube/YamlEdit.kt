package casa.nerds.lookout.kube

import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.R
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigInteger
import kotlin.math.abs

/** The object on the cluster holds another value where the YAML changes one, or the edit already: nothing was sent. */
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

  /** The word for a credential, where the object holds none it could stand for. */
  data object Hidden : YamlProblem
}

/**
 * A whole object edited as YAML: the text an editor opens on, what a text is read back as, and
 * the patch built from it. The fields the API server owns are left out of the text and
 * of every comparison, so the status a controller writes does not count as a change.
 */
object YamlEdit {

  /** [obj] without what the API server owns: `status` and the metadata it writes itself. */
  fun clean(obj: JsonObject): JsonObject {
    val metadata = (obj["metadata"] as? JsonObject)?.let { JsonObject(it - SERVER_METADATA) }
    return JsonObject((obj - "status").mapValues { (key, value) -> if (key == "metadata" && metadata != null) metadata else value })
  }

  /** The YAML an editor opens on for [obj]. */
  fun text(obj: JsonObject): String = write(clean(obj))

  /**
   * Reads [text] as the object [base] (cleaned) edited. Server-owned fields typed or pasted in
   * are dropped, as they are from the text an editor opens on. [written] is the object the text
   * was written from, for the credentials its words stand for, once it is held against a newer one.
   */
  fun read(text: String, base: JsonObject, written: JsonObject = base): YamlRead =
    parse(text, { it }) { obj, line ->
      for (field in IDENTITY) {
        val keys = field.split('.')
        val expected = base.string(keys)
        if (obj.string(keys) != expected) return@parse YamlRead.Bad(line(field), YamlProblem.Identity(field, expected.orEmpty()))
      }
      val whole = unmasked(obj, base, written)
      InlineCredentials.onlyWord(whole, base)?.let { return@parse YamlRead.Bad(line(it.joinToString(".")), YamlProblem.Hidden) }
      YamlRead.Ok(whole)
    }

  /**
   * [text] read as one object without what the API server owns, given to [ok] with the line a
   * field (`metadata.name`, `items.0.kind`) is on, or the line of the closest field above it that
   * is there; or where the text stops being an object, given to [bad].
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
        YamlTree.parse(text)
      } catch (e: YamlUnread) {
        val said = e.said.lineSequence().first().trim().removeSuffix(".")
        return bad(if (e.line == null) YamlRead.Bad(null, YamlProblem.Unreadable(said)) else YamlRead.Bad(e.line.coerceIn(1, lineCount(text)), YamlProblem.Syntax(said)))
      }
    if (root !is YamlTree.Mapping) return bad(YamlRead.Bad(root.line.coerceAtLeast(1), YamlProblem.NotAnObject))
    val obj = clean(root.json() as JsonObject)
    return ok(obj) { field ->
      val keys = field.split('.')
      (keys.indices.reversed().firstNotNullOfOrNull { root.node(keys.take(it + 1)) } ?: root).line.coerceAtLeast(1)
    }
  }

  /**
   * The patch that turns the object into [edited], given [now], the object as the cluster holds
   * it: only what the text changes of [base], the object it was written from
   * ([ObjectEdits.change]). What a controller or somebody else changed elsewhere in the object
   * stays as [now] has it. Refused when one value changed on both sides, or when [now] holds the
   * edit already. The patch is held to the `resourceVersion` of [now], so the API server refuses
   * it too if the object changes before the request lands.
   */
  fun patch(now: JsonObject, base: JsonObject, edited: JsonObject): ObjectEdits.Patch {
    val live = clean(now)
    if (live == base) return ObjectEdits.change(now, edited)
    val whole = joined(emptyList(), live, base, edited) { throw ObjectChangedException() } as JsonObject
    if (whole == live) throw ObjectChangedException()
    return ObjectEdits.change(now, whole)
  }

  /** Whether what [edited] changes of [base] and what [live] does, all three cleaned, are not the same values. */
  fun fits(live: JsonObject, base: JsonObject, edited: JsonObject): Boolean {
    var clash = false
    val _ = joined(emptyList(), live, base, edited) { clash = true }
    return !clash
  }

  /**
   * The object to hold [edited] against for it to win over [live] where both changed [base]:
   * [live] there, and [base] everywhere else, where a change of the cluster stays.
   */
  fun won(live: JsonObject, base: JsonObject, edited: JsonObject): JsonObject = won(emptyList(), live, base, edited) as JsonObject

  private fun won(at: List<String>, live: JsonElement?, base: JsonElement?, edited: JsonElement?): JsonElement? {
    if (live == base || edited == base || live == edited) return base
    val (l, b, e) = objects(at, live, base, edited) ?: return live
    return fields(b.keys + l.keys + e.keys, base != null) { won(at + it, l[it], b[it], e[it]) }
  }

  /** The value [live] and [edited] make together, each with what it changed of [base]; null for one that is not there. [clash] hears of a value both changed. */
  private fun joined(at: List<String>, live: JsonElement?, base: JsonElement?, edited: JsonElement?, clash: () -> Unit): JsonElement? {
    if (live == base || live == edited) return edited
    if (edited == base) return live
    val (l, b, e) = objects(at, live, base, edited) ?: return edited.also { clash() }
    return fields(l.keys + e.keys, live != null) { joined(at + it, l[it], b[it], e[it], clash) }
  }

  /** [sides] as objects, to compare field by field. Labels and annotations that are not there are none: the API server drops the map with its last key. */
  private fun objects(at: List<String>, vararg sides: JsonElement?): List<JsonObject>? =
    sides.map { it as? JsonObject ?: if (it == null && at in MAPS) JsonObject(emptyMap()) else return null }

  private fun fields(keys: Set<String>, there: Boolean, value: (String) -> JsonElement?): JsonObject? =
    JsonObject(keys.mapNotNull { key -> value(key)?.let { key to it } }.toMap()).takeIf { there || it.isNotEmpty() }

  /** What changes from [before] to [after], both as the API server gave them, as lines of the YAML the editor shows; a Secret's values stay hidden. */
  fun diff(before: JsonObject, after: JsonObject): List<DiffLine> =
    if (ObjectEdits.secret(before)) ObjectEdits.diff(before, after)
    else LineDiff.of(YamlWrite.text(masked(clean(before), clean(before))), YamlWrite.text(masked(clean(after), clean(before))))

  /**
   * [obj], made of [base], as the YAML [read] gives back unchanged against [base]; the credentials
   * [base] may hold in clear ([InlineCredentials], [ChartValues]) and its logins ([LoginWords]) are
   * written as a word, one typed since as it is.
   */
  fun write(obj: JsonObject, base: JsonObject = obj): String {
    val whole = InlineCredentials.replaced(obj) { path, value -> InlineCredentials.word(base, path, value)?.let { JsonPrimitive(it) } ?: value }
    return YamlWrite.text(LoginWords.hidden(ChartValues.hidden(whole, base), base))
  }

  /**
   * [obj] with each credential replaced by its word ([InlineCredentials.word], [ChartValues],
   * [LoginWords]), or by [YamlView.HIDDEN_NEW] where it is not what [before] holds.
   */
  internal fun masked(obj: JsonObject, before: JsonObject): JsonObject {
    val whole = InlineCredentials.replaced(obj) { path, value -> JsonPrimitive(InlineCredentials.word(before, path, value) ?: YamlView.HIDDEN_NEW) }
    return LoginWords.hidden(ChartValues.hidden(whole, before, YamlView.HIDDEN_NEW), before, YamlView.HIDDEN_NEW)
  }

  /**
   * [edited] with each value the editor showed as a word and left so put back as [base] holds
   * it: the credentials, the logins, and the last-applied annotation of an object of any kind.
   */
  fun unmasked(edited: JsonObject, base: JsonObject, written: JsonObject = base): JsonObject {
    val fields = InlineCredentials.replaced(edited) { path, value -> InlineCredentials.meant(written, base, path, value) ?: value }
    val whole = LoginWords.meant(ChartValues.meant(fields, written, base), written, base)
    return if (YamlView.appliedHidden(base)) whole else YamlView.withoutHiddenApplied(whole)
  }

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
  private fun keyOf(key: YamlTree.Scalar): String {
    val value = if (!key.plain) null else typed(key.content)
    if (value !is JsonPrimitive || value is JsonNull) return key.content
    return if ('.' in value.content) value.content.toDouble().toString() else value.content
  }

  /** What a tag of YAML itself makes of the scalar after it: `!!str no` is a string, `!!int "12"` a number. */
  private fun tagged(tag: String, node: YamlTree): JsonElement =
    when {
      tag !in STRING_TAGS && tag !in VALUE_TAGS -> node.json()
      node is YamlTree.Scalar -> typed(node.content).takeIf { tag in VALUE_TAGS } ?: JsonPrimitive(node.content)
      node is YamlTree.Null && tag in STRING_TAGS -> JsonPrimitive("")
      else -> node.json()
    }

  private fun YamlTree.json(): JsonElement =
    when (this) {
      is YamlTree.Mapping -> JsonObject(entries.associate { (key, value) -> keyOf(key) to value.json() })
      is YamlTree.Sequence -> JsonArray(items.map { it.json() })
      is YamlTree.Null -> JsonNull
      is YamlTree.Tagged -> tagged(tag, inner)
      is YamlTree.Scalar -> if (!plain) JsonPrimitive(content) else typed(content) ?: JsonPrimitive(content)
    }

  private fun YamlTree.Mapping.node(keys: List<String>): YamlTree? {
    var current: YamlTree = this
    for (k in keys) current = if (current is YamlTree.Sequence) current.items.getOrNull(k.toIntOrNull() ?: return null) ?: return null else (current as? YamlTree.Mapping)?.get(k) ?: return null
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
  private val MAPS = setOf(listOf("metadata", "labels"), listOf("metadata", "annotations"))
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
