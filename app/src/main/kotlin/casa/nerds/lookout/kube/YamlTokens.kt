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
 * Splits YAML into colorable spans, line by line: list dashes, keys, then the scalar after them,
 * and the lines of a block scalar as the text they are. It reads the block style [YamlWrite]
 * writes and plain YAML pasted elsewhere; anything it does not recognize stays uncolored rather
 * than wrong.
 */
object YamlTokens {

  fun of(text: String): List<YamlSpan> {
    val spans = mutableListOf<YamlSpan>()
    var offset = 0
    // The column a block scalar hangs under while its lines are read: they are text whatever they look like.
    var block: Int? = null
    for (line in text.split('\n')) {
      val indent = line.indexOfFirst { it != ' ' }
      val under = block
      if (under != null && (indent < 0 || indent > under)) {
        if (indent >= 0) spans += YamlSpan(offset + indent, offset + line.length, YamlToken.STRING)
      } else {
        block = line(line, offset, spans)
      }
      offset += line.length + 1
    }
    return spans
  }

  /** Colors one line; when it opens a block scalar (`key: |`), returns the column the lines of the block are indented past. */
  private fun line(line: String, at: Int, out: MutableList<YamlSpan>): Int? {
    var i = line.indexOfFirst { it != ' ' }
    if (i < 0) return null
    if (line[i] == '#') {
      out += YamlSpan(at + i, at + line.length, YamlToken.COMMENT)
      return null
    }
    var under = i
    while (i < line.length && line[i] == '-' && (i + 1 == line.length || line[i + 1] == ' ')) {
      out += YamlSpan(at + i, at + i + 1, YamlToken.PUNCT)
      under = i
      i += 2
    }
    if (i >= line.length) return null
    val colon = keyEnd(line, i)
    if (colon != null) {
      out += YamlSpan(at + i, at + colon, YamlToken.KEY)
      under = i
      i = colon + 1
      while (i < line.length && line[i] == ' ') i++
      if (i >= line.length) return null
    }
    val span = scalar(line.substring(i), at + i) ?: return null
    out += span
    return under.takeIf { BLOCK.matches(line.substring(i).trimEnd()) }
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
        InlineCredentials.isWord(v.removeSurrounding("\"")) -> YamlToken.HIDDEN
        v == "{}" || v == "[]" || BLOCK.matches(v) -> YamlToken.PUNCT
        v in LITERALS -> YamlToken.LITERAL
        v.toDoubleOrNull() != null -> YamlToken.NUMBER
        else -> YamlToken.STRING
      }
    return YamlSpan(at, at + v.length, token)
  }

  /** What opens a block scalar: literal or folded, with how it ends and its indent when it says them. */
  private val BLOCK = Regex("[|>][-+]?[1-9]?|[|>][1-9][-+]")

  private val LITERALS = setOf("true", "false", "null", "~", "yes", "no")
}
