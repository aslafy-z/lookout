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
      YamlRead.Ok(obj)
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
  fun diff(before: JsonObject, after: JsonObject): List<DiffLine> = LineDiff.of(write(clean(before)), write(clean(after)))

  /** [obj] as block YAML that [read] gives back unchanged: strings of several lines as literal blocks. */
  fun write(obj: JsonObject): String = buildString { block(obj, 0) }.ifEmpty { "{}\n" }

  private fun StringBuilder.block(element: JsonObject, indent: Int) {
    for ((key, value) in element) {
      append(" ".repeat(indent)).append(if (plain(key)) key else quoted(key)).append(':')
      value(value, indent)
    }
  }

  private fun StringBuilder.value(value: JsonElement, indent: Int) {
    when (value) {
      is JsonObject ->
        if (value.isEmpty()) append(" {}\n")
        else {
          append('\n')
          block(value, indent + 2)
        }
      is JsonArray ->
        if (value.isEmpty()) append(" []\n")
        else {
          append('\n')
          for (item in value) {
            append(" ".repeat(indent)).append('-')
            if (item is JsonObject && item.isNotEmpty()) append(' ').append(buildString { block(item, indent + 2) }.trimStart()) else value(item, indent + 2)
          }
        }
      JsonNull -> append(" null\n")
      is JsonPrimitive -> if (value.isString) string(value.content, indent) else append(' ').append(value.content).append('\n')
    }
  }

  private fun StringBuilder.string(s: String, indent: Int) {
    when {
      plain(s) -> append(' ').append(s).append('\n')
      literal(s) -> {
        val body = s.trimEnd('\n')
        val trailing = s.length - body.length
        append(" |").append(if (trailing == 0) "-" else if (trailing == 1) "" else "+").append('\n')
        for (line in body.split('\n')) {
          if (line.isNotEmpty()) append(" ".repeat(indent + 2)).append(line)
          append('\n')
        }
        repeat(trailing - 1) { append('\n') }
      }
      else -> append(' ').append(quoted(s)).append('\n')
    }
  }

  /** Whether [s] reads back as the same string without quotes around it. */
  private fun plain(s: String): Boolean {
    if (s.isEmpty() || s.trim() != s || typed(s) != null || NUMBER_LIKE.matches(s) || s.lowercase() in WORDS) return false
    val first = s[0]
    val starts = first.isLetterOrDigit() || first in "_/." || (first == '-' && s.length > 1 && (s[1].isLetter() || s[1] == '-') && !s.startsWith("---"))
    return starts && s.none(::shapeless) && ": " !in s && " #" !in s && !s.endsWith(':')
  }

  /** Whether [s], of several lines, can be written as a literal block: nothing a block would lose or misread. */
  private fun literal(s: String): Boolean {
    if ('\n' !in s || s.trimEnd('\n').isEmpty()) return false
    val lines = s.trimEnd('\n').split('\n')
    // A block takes its indent from its first line that is not empty: one that starts with a space would give its own.
    if (lines.first { it.isNotEmpty() }.startsWith(' ')) return false
    return lines.none { line -> line.any { it != '\t' && shapeless(it) } || (line.isNotEmpty() && line.isBlank()) || line.endsWith(' ') || line.endsWith('\t') }
  }

  /** [s] in double quotes, on one line: line breaks, tabs and what has no shape are written as escapes. */
  private fun quoted(s: String): String = buildString {
    append('"')
    for (c in s) {
      when {
        c == '"' -> append("\\\"")
        c == '\\' -> append("\\\\")
        c == '\n' -> append("\\n")
        c == '\r' -> append("\\r")
        c == '\t' -> append("\\t")
        shapeless(c) -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
        else -> append(c)
      }
    }
    append('"')
  }

  /**
   * Whether [c] is a character a person cannot see and a YAML reader may take for something
   * else: a control character, a line or paragraph separator, a byte order mark.
   */
  private fun shapeless(c: Char): Boolean = c < ' ' || c in '\u007f'..'\u009f' || c == '\u2028' || c == '\u2029' || c == '\ufeff'

  /** What a scalar written without quotes is when it is not a string: null, a boolean or a number. */
  private fun typed(s: String): JsonElement? =
    when {
      s.isEmpty() || s == "~" || s == "null" || s == "Null" || s == "NULL" -> JsonNull
      s == "true" || s == "True" || s == "TRUE" -> JsonPrimitive(true)
      s == "false" || s == "False" || s == "FALSE" -> JsonPrimitive(false)
      NUMBER.matches(s) -> KubeClient.json.parseToJsonElement(s)
      else -> null
    }

  private fun YamlNode.json(lines: List<String>): JsonElement =
    when (this) {
      is YamlMap -> JsonObject(entries.entries.associate { (key, value) -> key.content to value.json(lines) })
      is YamlList -> JsonArray(items.map { it.json(lines) })
      is YamlNull -> JsonNull
      is YamlTaggedNode -> innerNode.json(lines)
      is YamlScalar -> {
        // A scalar that starts with a quote or a block marker is a string whatever it holds.
        val start = lines.getOrNull(location.line - 1)?.getOrNull(location.column - 1)
        if (start != null && start in "\"'|>") JsonPrimitive(content) else typed(content) ?: JsonPrimitive(content)
      }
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
   */
  private fun refused(text: String): Pair<Int, Int>? {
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
  private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?")

  /** Strings another YAML reader could take for a number: written in quotes. */
  private val NUMBER_LIKE = Regex("[-+]?\\.?[0-9][0-9_,.:xXoOa-fA-FeE+-]*|[-+]?\\.(inf|Inf|INF)|\\.(nan|NaN|NAN)")

  /** Strings YAML 1.1 readers, kubectl among them, take for a boolean or a null: written in quotes. */
  private val WORDS = setOf("true", "false", "null", "yes", "no", "on", "off", "y", "n")
}
