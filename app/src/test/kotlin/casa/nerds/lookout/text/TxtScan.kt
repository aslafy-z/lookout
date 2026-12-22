package casa.nerds.lookout.text

/**
 * Finds where Kotlin source puts a [Txt] straight into a string: a template, a concatenation,
 * `toString()`, or an argument of `stringResource`, `pluralStringResource`, `getString`,
 * `getQuantityString` or `format`. All of these compile and freeze the words of the [Txt] in the
 * language of that moment, where the screen should put it in words.
 *
 * It reads source as text, so it knows a [Txt] by how it is declared: a name typed `Txt` in the
 * same file, a call of a function declared to return `Txt`, or a property typed `Txt` whose
 * name no other declaration of the sources gives another type. A property name that is a
 * `Txt` in one class and a `String` in another (`message`, `title`) is not told apart, and
 * neither is a value whose type is only inferred.
 */
class TxtScan(sources: Map<String, String>) {
  data class Finding(val file: String, val line: Int, val what: String) {
    override fun toString() = "$file:$line: $what"
  }

  private val code: Map<String, Lexed> = sources.mapValues { lex(it.value) }

  /** Functions called by their name alone every declaration of which returns a `Txt`. */
  private val bare: Set<String>

  /** The same for functions called on something. */
  private val dotted: Set<String>

  /** Property names every typed declaration of which is a `Txt`. */
  private val properties: Set<String>

  init {
    val declared = code.values.flatMap { functions(it.masked) }
    fun allTxt(of: List<Declared>) = of.groupBy({ it.name }, { it.type }).filterValues { types -> types.all(::isTxt) }.keys
    val topLevel = declared.filter { it.topLevel }
    bare = allTxt(topLevel) + (allTxt(declared) - topLevel.map { it.name }.toSet())
    dotted = allTxt(declared.filter { !it.topLevel })
    val typed = code.values.flatMap { PROPERTY.findAll(it.masked).map { m -> m.groupValues[1] to m.groupValues[2] } }.groupBy({ it.first }, { it.second })
    properties = typed.filterValues { types -> types.all(::isTxt) }.keys
  }

  /** A call of a function by [name] with its [arguments] as written, their strings emptied. */
  class Call(val file: String, val line: Int, val name: String, val arguments: List<String>)

  /** The calls of the functions [named], out of string templates. */
  fun calls(named: Set<String>): List<Call> {
    val call = Regex("""\b(${named.joinToString("|")})\s*\(""")
    return code.flatMap { (file, lexed) ->
      call.findAll(lexed.masked).map { m -> Call(file, lexed.masked.substring(0, m.range.first).count { it == '\n' } + 1, m.groupValues[1], arguments(lexed.masked, m.range.last)) }
    }
  }

  fun findings(): List<Finding> = code.flatMap { (file, lexed) -> findings(file, lexed) }.sortedWith(compareBy({ it.file }, { it.line }))

  private fun findings(file: String, lexed: Lexed): List<Finding> {
    val masked = lexed.masked
    val declared = NAME.findAll(masked).map { it.groupValues[1] to it.groupValues[2] }.groupBy({ it.first }, { it.second })
    val assigned =
      ASSIGNED.findAll(masked)
        .filter { m ->
          val value = postfix(masked, m.range.last + 1)
          value == masked.substring(m.range.last + 1).substringBefore('\n').trim() && isTxt(value, emptySet())
        }
        .map { it.groupValues[1] }
        .toSet()
    // A name the file also gives another type is left out: which one is meant depends on the scope.
    val locals = declared.filterValues { types -> types.all(::isTxt) }.keys + assigned.filter { it !in declared }
    fun txt(expression: String) = isTxt(expression, locals)
    val found = mutableListOf<Finding>()

    fun scan(text: String, firstLine: Int) {
      fun line(offset: Int) = firstLine + text.substring(0, offset).count { it == '\n' }
      FORMATTER.findAll(text).forEach { call ->
        arguments(text, call.range.last).forEach { argument ->
          val value = argument.substringAfter(" = ", argument).trim().removePrefix("*")
          if (txt(value)) found += Finding(file, line(call.range.first), "$value passed to ${call.groupValues[1]}")
        }
      }
      CONCATENATED.findAll(text).forEach { plus ->
        val operand = postfix(text, plus.range.last + 1)
        // After a Txt, `+` joins texts: the string and what follows it are parts of a Txt.
        val before = text.substring(0, plus.range.first).trimEnd().removeSuffix("\"").trimEnd()
        val joins = before.endsWith("+") && txt(receiver(before, before.length - 1).trim())
        if (!joins && txt(operand)) found += Finding(file, line(plus.range.first), "$operand added to a string")
      }
      TO_STRING.findAll(text).forEach { call ->
        val receiver = receiver(text, call.range.first).trim()
        if (txt(receiver)) found += Finding(file, line(call.range.first), "$receiver.toString()")
      }
    }

    fun templates(of: Lexed, firstLine: Int) {
      of.templates.forEach { (line, expression) ->
        val at = firstLine + line - 1
        if (txt(expression)) found += Finding(file, at, "\${$expression} in a string template")
        // What a template holds is code of its own, with its own strings.
        if (expression.any { !it.isJavaIdentifierPart() }) {
          val inner = lex(expression)
          scan(inner.masked, at)
          templates(inner, at)
        }
      }
    }

    scan(masked, 1)
    templates(lexed, 1)
    return found
  }

  /** Whether [expression], a name, a property or a call with what it is called on, is a `Txt`. */
  private fun isTxt(expression: String, locals: Set<String>): Boolean {
    val e = expression.trim().removeSuffix("!!")
    if (e.isEmpty() || postfix(e, 0) != e) return false
    if (e.endsWith(")")) {
      val open = opening(e, e.length - 1)
      val name = IDENTIFIER_BEFORE.find(e.substring(0, open))?.value ?: return false
      return if (name.length == open) name in bare else name in dotted
    }
    if (!e.last().isJavaIdentifierPart()) return false
    val name = e.takeLastWhile { it.isJavaIdentifierPart() }
    return if (name.length == e.length) name in locals else name in properties
  }

  private class Lexed(val masked: String, val templates: List<Pair<Int, String>>)

  /** A function as declared: [type] is what it says it returns, empty when it does not say. */
  private class Declared(val name: String, val type: String, val topLevel: Boolean)

  private companion object {
    val FUNCTION = Regex("""(?m)^([ \t]*)[\w ]*\bfun\s+(?:<[^>]+>\s*)?([\w.<>?, ]+\.)?(\w+)\s*\(""")
    val RETURNS = Regex("""\s*:\s*([\w.<>?]+)""")
    val PROPERTY = Regex("""\bva[lr]\s+(?:[\w.<>?]+\.)?(\w+)\s*:\s*([\w.<>?]+)""")
    val NAME = Regex("""\b(\w+)\s*:\s*([\w.<>?]+)""")
    val ASSIGNED = Regex("""\bva[lr]\s+(\w+)\s*=\s*""")
    val FORMATTER = Regex("""\b(stringResource|pluralStringResource|getString|getQuantityString|format)\s*\(""")
    val CONCATENATED = Regex(""""\s*\+\s*""")
    val TO_STRING = Regex("""\??\.toString\(\)""")
    val IDENTIFIER_BEFORE = Regex("""\w+$""")

    fun isTxt(type: String) = type.removeSuffix("?") == "Txt"

    fun functions(masked: String): List<Declared> =
      FUNCTION.findAll(masked)
        .map { m ->
          val type = RETURNS.matchAt(masked, closing(masked, m.range.last) + 1)?.groupValues?.get(1).orEmpty()
          Declared(m.groupValues[3], type, topLevel = m.groupValues[1].isEmpty() && m.groupValues[2].isEmpty())
        }
        .toList()

    /** The index of the parenthesis that [close] closes in [s]. */
    fun opening(s: String, close: Int): Int {
      var depth = 0
      for (i in close downTo 0) {
        when (s[i]) {
          ')', ']', '}' -> depth++
          '(', '[', '{' -> if (--depth == 0) return i
        }
      }
      return 0
    }

    fun closing(s: String, open: Int): Int {
      var depth = 0
      for (i in open until s.length) {
        when (s[i]) {
          '(', '[', '{' -> depth++
          ')', ']', '}' -> if (--depth == 0) return i
        }
      }
      return s.length - 1
    }

    /** The name, the properties and the calls that follow one another from [start] in [s]: `a.b(c)?.d`. */
    fun postfix(s: String, start: Int): String {
      var i = start
      while (i < s.length) {
        val c = s[i]
        when {
          c.isJavaIdentifierPart() || c == '.' -> i++
          c == '?' && s.getOrNull(i + 1) == '.' -> i += 2
          c == '!' && s.getOrNull(i + 1) == '!' -> i += 2
          c == '(' || c == '[' -> i = closing(s, i) + 1
          else -> break
        }
      }
      return s.substring(start, i).trimEnd('.')
    }

    /** The name, the properties and the calls that end before [end] in [s], read backwards. */
    fun receiver(s: String, end: Int): String {
      var i = end - 1
      while (i >= 0 && s[i] == ' ') i--
      while (i >= 0) {
        val c = s[i]
        when {
          c.isJavaIdentifierPart() || c == '.' || c == '?' || c == '!' -> i--
          c == ')' || c == ']' -> i = opening(s, i) - 1
          else -> break
        }
      }
      return s.substring(i + 1, end)
    }

    /** The arguments of the call whose parenthesis opens at [open], split where a comma is its own. */
    fun arguments(s: String, open: Int): List<String> {
      val close = closing(s, open)
      val arguments = mutableListOf<String>()
      var depth = 0
      var from = open + 1
      for (i in open + 1 until close) {
        when (s[i]) {
          '(', '[', '{' -> depth++
          ')', ']', '}' -> depth--
          ',' ->
            if (depth == 0) {
              arguments += s.substring(from, i)
              from = i + 1
            }
        }
      }
      return (arguments + s.substring(from, close.coerceAtLeast(from))).map { it.trim() }.filter { it.isNotEmpty() }
    }

    /**
     * [source] without its comments and with every string emptied to `""`, line for line, and
     * the expressions its string templates hold, each with its line.
     */
    fun lex(source: String): Lexed {
      val masked = StringBuilder()
      val templates = mutableListOf<Pair<Int, String>>()
      var line = 1
      var i = 0

      /** Reads the string that opens at [start], counting its lines; returns the index after it. */
      fun string(start: Int): Int {
        val raw = source.startsWith("\"\"\"", start)
        var k = start + if (raw) 3 else 1
        while (k < source.length) {
          val c = source[k]
          when {
            raw && source.startsWith("\"\"\"", k) -> {
              while (source.startsWith("\"\"\"\"", k)) k++
              return k + 3
            }
            !raw && c == '"' -> return k + 1
            !raw && c == '\\' -> k += 2
            c == '$' && source.getOrNull(k + 1) == '{' -> {
              val at = line
              var depth = 0
              var end = k + 1
              while (end < source.length) {
                when (source[end]) {
                  '\n' -> line++
                  '{' -> depth++
                  '}' -> if (--depth == 0) break
                  '"' -> end = string(end) - 1
                }
                end++
              }
              templates += at to source.substring(k + 2, end.coerceAtMost(source.length))
              k = end + 1
            }
            c == '$' && source.getOrNull(k + 1)?.isJavaIdentifierStart() == true -> {
              var end = k + 1
              while (end < source.length && source[end].isJavaIdentifierPart()) end++
              templates += line to source.substring(k + 1, end)
              k = end
            }
            else -> {
              if (c == '\n') line++
              k++
            }
          }
        }
        return k
      }

      while (i < source.length) {
        val c = source[i]
        when {
          source.startsWith("//", i) -> i = source.indexOf('\n', i).let { if (it < 0) source.length else it }
          source.startsWith("/*", i) -> {
            val end = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
            for (k in i until end) {
              if (source[k] == '\n') {
                masked.append('\n')
                line++
              }
            }
            i = end
          }
          c == '"' -> {
            val before = line
            i = string(i)
            masked.append("\"\"")
            repeat(line - before) { masked.append('\n') }
          }
          c == '\'' -> {
            val end = if (source.getOrNull(i + 1) == '\\') source.indexOf('\'', i + 3) else i + 2
            masked.append("' '")
            i = (if (end < 0) source.length else end) + 1
          }
          else -> {
            if (c == '\n') line++
            masked.append(c)
            i++
          }
        }
      }
      return Lexed(masked.toString(), templates)
    }
  }
}
