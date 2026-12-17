package casa.nerds.lookout.kube

/** What a suggestion of [YamlComplete] puts in a text: [insert] in place of [start] to [end], the cursor after it. [label] is what the row shows. */
data class YamlSuggestion(val label: String, val insert: String, val start: Int, val end: Int)

/**
 * What the schema of a kind suggests at a cursor in its YAML, as a row over the keyboard shows it:
 * on a line that holds no key yet, the fields of the object the line is in that the text does not
 * set, those the schema requires first, the ones that start with what is typed; after a `key: `,
 * the values the schema allows the field (its enum, or `true` and `false`). A field that holds an
 * object or a list comes with its line break and the indent of what goes under it, and the first
 * field of a list item with its dash. Fields are suggested only at the end of a line, a value in
 * place of the whole word the cursor is in.
 */
object YamlComplete {

  /** The most suggestions a row gets. */
  const val MOST = 12

  fun at(text: String, cursor: Int, schema: KindSchema): List<YamlSuggestion> {
    val at = cursor.coerceIn(0, text.length)
    val start = text.lastIndexOf('\n', at - 1) + 1
    val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
    val before = text.substring(start, at)
    val after = text.substring(at, end).removeSuffix("\r")
    if ('#' in before) return emptyList()
    val head = HEAD.matchEntire(before) ?: return emptyList()
    val column = head.groups[1]!!.value.length
    val keyed = KEYED.matchEntire(before.substring(column))
    if (keyed != null) {
      val rest = after.takeWhile { !it.isWhitespace() && it != '#' }
      return values(text, at, schema, keyed.groups[1]!!.value, rest)
    }
    return if (after.isBlank()) keys(text, at, start, column, before.substring(column), '-' in head.groups[1]!!.value, schema) else emptyList()
  }

  private fun values(text: String, at: Int, schema: KindSchema, typed: String, rest: String): List<YamlSuggestion> {
    val entry = KindSchemas.at(schema, YamlPath.at(text, at)) ?: return emptyList()
    val allowed = entry.values.ifEmpty { if (entry.type == "boolean") listOf("true", "false") else emptyList() }
    return allowed.filter { it.startsWith(typed, ignoreCase = true) && it != typed + rest }.take(MOST).map { YamlSuggestion(it, it, at - typed.length, at + rest.length) }
  }

  private fun keys(text: String, at: Int, lineStart: Int, column: Int, typed: String, dashed: Boolean, schema: KindSchema): List<YamlSuggestion> {
    if (typed.any { it == ':' || it == ' ' || it == '\t' || it == '"' || it == '\'' }) return emptyList()
    val above = YamlPath.at(text, at)
    val holder = if (above.isEmpty()) null else KindSchemas.at(schema, above) ?: return emptyList()
    // Right under a map, a line names a key of the map's own, which no schema lists.
    if (holder != null && above.last() == holder.name && holder.steps.endsWith(".*")) return emptyList()
    val level = if (holder == null) KindSchemas.fields(schema) else KindSchemas.children(schema, holder)
    if (level.isEmpty()) return emptyList()
    val (set, inItem) = siblings(text, lineStart, column)
    // Right under a list, the line starts the first item: the field comes with its dash.
    val dash = holder != null && holder.type.startsWith("[]") && !dashed && !inItem
    val at0 = at - typed.length
    // A new item goes at the column of the list's items below it, which may stand left of the line's indent (a list not indented under its key).
    val itemAt = if (dash) itemColumn(text, lineStart, column) else column
    return level
      .filter { it.name !in set && it.name.startsWith(typed, ignoreCase = true) && it.name != typed }
      .sortedByDescending { it.required }
      .take(MOST)
      .map { if (dash) YamlSuggestion(it.name, "- " + it.name + opening(it, itemAt + 2), if (itemAt < column) lineStart + itemAt else at0, at) else YamlSuggestion(it.name, it.name + opening(it, column), at0, at) }
  }

  /** What follows a field's name: `: ` for a value, a line break and the indent of its fields for an object, of its first item for a list. */
  private fun opening(entry: SchemaEntry, column: Int): String =
    when {
      entry.type.startsWith("[]") -> ":\n" + " ".repeat(column) + "- "
      entry.opens || entry.type.startsWith("map[") || entry.type == "Object" -> ":\n" + " ".repeat(column + 2)
      else -> ": "
    }

  /**
   * The keys already set next to the line that starts at [lineStart], whose key starts at
   * [column]: the lines around it with a key at that column, up to a line less indented, the
   * start of another list item or a document marker. Second, whether the line is in a list item.
   */
  private fun siblings(text: String, lineStart: Int, column: Int): Pair<Set<String>, Boolean> {
    val lines = text.split('\n')
    val current = text.substring(0, lineStart).count { it == '\n' }
    val found = HashSet<String>()
    var inItem = item(lines[current].removeSuffix("\r"), column)
    // Upward stops at the item the line is in; downward at the next item.
    if (!inItem) {
      for (i in current - 1 downTo 0) {
        val line = lines[i].removeSuffix("\r")
        if (line.isBlank() || line.trimStart().startsWith("#")) continue
        if (marker(line)) break
        val keyAt = HEAD.find(line)?.groups?.get(1)?.value?.let(::keyColumn) ?: continue
        val lead = line.indexOfFirst { it != ' ' }
        if (keyAt == column) KEY.find(line.drop(column))?.let { found += it.groups[1]!!.value }
        if (item(line, column)) inItem = true
        if (lead < column || item(line, column)) break
      }
    }
    for (i in current + 1 until lines.size) {
      val line = lines[i].removeSuffix("\r")
      if (line.isBlank() || line.trimStart().startsWith("#")) continue
      if (marker(line)) break
      val lead = line.indexOfFirst { it != ' ' }
      if (lead < column || item(line, column)) break
      if (lead == column) KEY.find(line.drop(column))?.let { found += it.groups[1]!!.value }
    }
    return found to inItem
  }

  /**
   * The column the dash of a new item stands at on the line at [lineStart], indented to
   * [column]: that of the next item below, when it stands up to two columns left; else [column].
   */
  private fun itemColumn(text: String, lineStart: Int, column: Int): Int {
    val next = text.substring(lineStart).split('\n').drop(1).map { it.removeSuffix("\r") }.firstOrNull { it.isNotBlank() && !it.trimStart().startsWith("#") } ?: return column
    val lead = next.indexOfFirst { it != ' ' }
    return if (lead in column - 2 until column && next[lead] == '-' && (lead + 1 == next.length || next[lead + 1] == ' ')) lead else column
  }

  private fun marker(line: String): Boolean = (line.startsWith("---") || line.startsWith("...")) && (line.length == 3 || line[3] == ' ' || line[3] == '\t')

  /** Whether [line] starts a list item whose first key stands at [column]. */
  private fun item(line: String, column: Int): Boolean {
    val head = HEAD.find(line) ?: return false
    val lead = head.groups[1]!!.value
    return keyColumn(lead) == column && '-' in lead
  }

  /** Where the key of a line with [lead] stands: under a dash alone at the line's end, past the dash and its space. */
  private fun keyColumn(lead: String): Int = if (lead.endsWith("-")) lead.length + 1 else lead.length

  /** The indent of a line and its list dashes (a dash alone at its end too), up to where its key starts. */
  private val HEAD = Regex("""^((?: *-(?: +|$))* *)([\s\S]*)$""")

  /** A line from where its key starts, the key written and what is typed of its value after it. */
  private val KEYED = Regex("""^[^\s:#"'][^:#]*?: +(\S*)$""")

  /** A plain key at the start of a text. */
  private val KEY = Regex("""^([^\s:#"'\-][^:#]*?):(?:\s|$)""")
}
