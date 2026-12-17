package casa.nerds.lookout.kube

/**
 * Where a place in a YAML text stands in the object it writes: the keys from the root down to
 * the key of its line, list items stepped through (`spec.template.spec.containers.image` for
 * the `image:` of a container). It reads the block style [YamlWrite] writes and plain YAML
 * typed or pasted: lists indented under their key or not, quoted keys, block scalars, comments,
 * tabs and CRLF line ends. A line still being typed is read as far as it goes.
 */
object YamlPath {

  /**
   * The keys down to the line that holds [offset]: its own key last when it has one, else the
   * keys it sits under (a list item with no key, a line of a block scalar, a comment or a blank
   * line, under the keys left of where it starts). Empty at the root and on a document marker.
   */
  fun at(text: String, offset: Int): List<String> {
    val lines = text.split('\n').map { it.removeSuffix("\r") }
    val target = lineOf(text, offset.coerceIn(0, text.length))
    // The keys open at each line, by the column each key starts at.
    val open = ArrayList<Pair<Int, String>>()
    // The column of the line that opened a block scalar: deeper lines are its text.
    var block: Int? = null
    for ((index, line) in lines.withIndex()) {
      val lead = line.indexOfFirst { it != ' ' && it != '\t' }
      val under = block
      if (under != null && (lead < 0 || lead > under)) {
        if (index == target) return open.map { it.second }
        continue
      }
      block = null
      if (marker(line)) {
        open.clear()
        if (index == target) return emptyList()
        continue
      }
      if (lead < 0 || line[lead] == '#') {
        // A blank line stands where the cursor on it stands: past its last space.
        val column = if (lead < 0) line.length else lead
        if (index == target) return open.filter { it.first < column }.map { it.second }
        continue
      }
      var at = lead
      var dash: Int? = null
      while (at < line.length && line[at] == '-' && (at + 1 == line.length || line[at + 1] == ' ' || line[at + 1] == '\t')) {
        if (dash == null) dash = at
        at += 2
        while (at < line.length && (line[at] == ' ' || line[at] == '\t')) at++
      }
      // A list item belongs to the key above it, which may stand at the item's own column; a key closes the keys at its column and deeper.
      if (dash != null) open.removeAll { it.first > dash } else open.removeAll { it.first >= lead }
      val key = if (at < line.length) key(line, at) else null
      if (key != null) {
        open.removeAll { it.first >= at }
        open += at to key.first
        // The lines of the block are those indented past its key, which in a list item stands right of the dash.
        if (BLOCK.matches(line.substring(key.second).trim())) block = at
      } else if (dash != null && BLOCK.matches(line.substring(at).trim())) {
        block = dash
      }
      if (index == target) return open.map { it.second }
    }
    return open.map { it.second }
  }

  /**
   * The value [key] has at the root of [text], plain or quoted on its own line (`kind: Pod`),
   * where the text names its kind; null when no line at the root gives it one.
   */
  fun root(text: String, key: String): String? {
    for (raw in text.lineSequence()) {
      val line = raw.removeSuffix("\r")
      if (line.isEmpty() || line[0] == ' ' || line[0] == '\t' || line[0] == '-' || marker(line)) continue
      val found = key(line, 0)?.takeIf { it.first == key } ?: continue
      val value = line.substring(found.second).substringBefore(" #").trim()
      return value.removeSurrounding("\"").removeSurrounding("'").takeIf { it.isNotEmpty() }
    }
    return null
  }

  /** Whether [line] is a document marker, `---` or `...` alone or before a space: `---x: 1` is a key. */
  private fun marker(line: String): Boolean =
    (line.startsWith("---") || line.startsWith("...")) && (line.length == 3 || line[3] == ' ' || line[3] == '\t')

  /** The index of the line that holds [offset]. */
  private fun lineOf(text: String, offset: Int): Int {
    var line = 0
    for (i in 0 until offset) if (text[i] == '\n') line++
    return line
  }

  /** The key that starts at [from] in [line], unquoted, and where its value starts; null when the line holds no key there. */
  private fun key(line: String, from: Int): Pair<String, Int>? {
    val quote = line[from]
    if (quote == '"' || quote == '\'') {
      var j = from + 1
      val name = StringBuilder()
      while (j < line.length) {
        val c = line[j]
        // An escape in double quotes, a doubled quote in single ones: the character after it is the key's. Escapes are not
        // decoded (`\n` reads `n`): a key that holds one is a name of a map, which no schema looks up.
        if ((quote == '"' && c == '\\' || quote == '\'' && c == '\'' && line.getOrNull(j + 1) == '\'') && j + 1 < line.length) {
          name.append(line[j + 1])
          j += 2
          continue
        }
        if (c == quote) break
        name.append(c)
        j++
      }
      if (j >= line.length) return null
      j++
      while (j < line.length && (line[j] == ' ' || line[j] == '\t')) j++
      return if (j < line.length && line[j] == ':' && ends(line, j + 1)) name.toString() to j + 1 else null
    }
    if (quote == '{' || quote == '[' || quote == '#') return null
    var j = from
    while (j < line.length) {
      if (line[j] == ':' && ends(line, j + 1)) return line.substring(from, j).trimEnd().takeIf { it.isNotEmpty() }?.let { it to j + 1 }
      if ((line[j] == ' ' || line[j] == '\t') && j + 1 < line.length && line[j + 1] == '#') return null
      j++
    }
    return null
  }

  /** Whether a key's colon at [at] - 1 ends it: the line ends there or a space follows. */
  private fun ends(line: String, at: Int): Boolean = at == line.length || line[at] == ' ' || line[at] == '\t'

  /** What opens a block scalar, as [YamlTokens] reads one: literal or folded, how it ends and its indent when it says them; a comment may follow. */
  private val BLOCK = Regex("""([|>][-+]?[1-9]?|[|>][1-9][-+])(\s+#.*)?""")
}
