package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Writes JSON as block YAML, the one way Lookout writes it: what a page shows and what the editor
 * opens on are the same text. A string of several lines is a literal block, as `kubectl` writes
 * it; any other string is plain where a YAML reader gives the same string back, else in double
 * quotes. [YamlEdit.read] gives back every value as it was written.
 */
object YamlWrite {

  fun text(obj: JsonObject): String = buildString { block(obj, 0) }.ifEmpty { "{}\n" }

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
    if (s.isEmpty() || s.trim() != s || NUMBER_LIKE.matches(s) || s.lowercase() in WORDS) return false
    val first = s[0]
    val starts = first.isLetterOrDigit() || first in "_/." || (first == '-' && s.length > 1 && (s[1].isLetter() || s[1] == '-') && !s.startsWith("---"))
    return starts && s.none(::shapeless) &&": " !in s && " #" !in s && !s.endsWith(':')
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

  /** Strings a YAML reader could take for a number: written in quotes. */
  private val NUMBER_LIKE = Regex("[-+]?\\.?[0-9][0-9_,.:xXoOa-fA-FeE+-]*|[-+]?\\.(inf|Inf|INF)|\\.(nan|NaN|NAN)")

  /** Strings YAML 1.1 readers, kubectl among them, take for a boolean or a null: written in quotes. */
  private val WORDS = setOf("true", "false", "null", "yes", "no", "on", "off", "y", "n")
}
