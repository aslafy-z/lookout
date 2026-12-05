package casa.nerds.lookout.kube

/** What a stretch of YAML is, for coloring it. */
enum class YamlToken {
  KEY,
  STRING,
  NUMBER,
  LITERAL,
  PUNCT,
  COMMENT,
  HIDDEN,
}

/** A token of [YamlTokens.of]: [start] inclusive, [end] exclusive, in the whole text. */
data class YamlSpan(val start: Int, val end: Int, val token: YamlToken)

/**
 * Splits YAML into colorable spans, line by line: list dashes, keys, then the scalar after them.
 * It reads the block style [YamlView] writes and plain YAML pasted elsewhere; anything it does not
 * recognize stays uncolored rather than wrong.
 */
object YamlTokens {

  fun of(text: String): List<YamlSpan> {
    val spans = mutableListOf<YamlSpan>()
    var offset = 0
    for (line in text.split('\n')) {
      line(line, offset, spans)
      offset += line.length + 1
    }
    return spans
  }

  private fun line(line: String, at: Int, out: MutableList<YamlSpan>) {
    var i = line.indexOfFirst { it != ' ' }
    if (i < 0) return
    if (line[i] == '#') {
      out += YamlSpan(at + i, at + line.length, YamlToken.COMMENT)
      return
    }
    while (i < line.length && line[i] == '-' && (i + 1 == line.length || line[i + 1] == ' ')) {
      out += YamlSpan(at + i, at + i + 1, YamlToken.PUNCT)
      i += 2
    }
    if (i >= line.length) return
    val colon = keyEnd(line, i)
    if (colon != null) {
      out += YamlSpan(at + i, at + colon, YamlToken.KEY)
      i = colon + 1
      while (i < line.length && line[i] == ' ') i++
      if (i >= line.length) return
    }
    scalar(line.substring(i), at + i)?.let { out += it }
  }

  /** Where the key before `: ` (or a final `:`) ends, unless the text there is a quoted scalar. */
  private fun keyEnd(line: String, from: Int): Int? {
    if (line[from] == '"' || line[from] == '\'') return null
    var j = from
    while (j < line.length) {
      if (line[j] == ':' && (j + 1 == line.length || line[j + 1] == ' ')) return j.takeIf { it > from }
      if (line[j] == ' ' && j + 1 < line.length && line[j + 1] == '#') return null
      j++
    }
    return null
  }

  private fun scalar(value: String, at: Int): YamlSpan? {
    val v = value.trimEnd()
    val token =
      when {
        v.isEmpty() -> return null
        v == "<hidden>" || v == "\"<hidden>\"" -> YamlToken.HIDDEN
        v == "{}" || v == "[]" || v == "|" || v == ">" || v == "|-" || v == ">-" -> YamlToken.PUNCT
        v in LITERALS -> YamlToken.LITERAL
        v.toDoubleOrNull() != null -> YamlToken.NUMBER
        else -> YamlToken.STRING
      }
    return YamlSpan(at, at + v.length, token)
  }

  private val LITERALS = setOf("true", "false", "null", "~", "yes", "no")
}
