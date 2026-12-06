package casa.nerds.lookout.kube

/** What a line of a diff is: kept, added, removed, or the place in the document where a run of changes sits. */
enum class DiffMark {
  SAME,
  ADDED,
  REMOVED,
  WHERE,
}

data class DiffLine(val mark: DiffMark, val text: String)

/**
 * A line diff of two YAML documents: the changed lines with a few lines around them, each run
 * headed by where it sits in the document (the keys above it), since a few lines of context
 * rarely name the container they belong to.
 */
object LineDiff {

  /** The changes from [before] to [after], with [context] kept lines around each; empty when they are the same. */
  fun of(before: String, after: String, context: Int = 3): List<DiffLine> {
    val script = script(before.trimEnd('\n').split('\n'), after.trimEnd('\n').split('\n'))
    val changed = script.indices.filter { script[it].mark != DiffMark.SAME }
    if (changed.isEmpty()) return emptyList()
    val out = mutableListOf<DiffLine>()
    var start = changed.first()
    var end = start
    fun flush() {
      out += DiffLine(DiffMark.WHERE, where(script, start))
      out += script.subList((start - context).coerceAtLeast(0), (end + context + 1).coerceAtMost(script.size))
    }
    for (i in changed.drop(1)) {
      // Two changes whose contexts touch read as one run.
      if (i - end > 2 * context + 1) {
        flush()
        start = i
      }
      end = i
    }
    flush()
    return out
  }

  /** [lines] as text to copy: `+`, `-` or a space before each line, `@@` before each place. */
  fun text(lines: List<DiffLine>): String =
    lines.joinToString("\n", postfix = "\n") { line ->
      when (line.mark) {
        DiffMark.SAME -> "  " + line.text
        DiffMark.ADDED -> "+ " + line.text
        DiffMark.REMOVED -> "- " + line.text
        DiffMark.WHERE -> "@@ " + line.text
      }
    }

  /** Every line of both documents in order, marked: the longest common subsequence is what is kept. */
  private fun script(a: List<String>, b: List<String>): List<DiffLine> {
    var head = 0
    while (head < a.size && head < b.size && a[head] == b[head]) head++
    var tail = 0
    while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
    val x = a.subList(head, a.size - tail)
    val y = b.subList(head, b.size - tail)
    val out = a.subList(0, head).mapTo(mutableListOf()) { DiffLine(DiffMark.SAME, it) }
    if (x.size.toLong() * y.size > MAX_CELLS) {
      x.mapTo(out) { DiffLine(DiffMark.REMOVED, it) }
      y.mapTo(out) { DiffLine(DiffMark.ADDED, it) }
    } else {
      // lcs[i][j]: the length of the longest common subsequence of x from i and y from j.
      val lcs = Array(x.size + 1) { IntArray(y.size + 1) }
      for (i in x.indices.reversed()) for (j in y.indices.reversed()) lcs[i][j] = if (x[i] == y[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
      var i = 0
      var j = 0
      while (i < x.size || j < y.size) {
        when {
          i < x.size && j < y.size && x[i] == y[j] -> {
            out += DiffLine(DiffMark.SAME, x[i])
            i++
            j++
          }
          i < x.size && (j == y.size || lcs[i + 1][j] >= lcs[i][j + 1]) -> out += DiffLine(DiffMark.REMOVED, x[i++])
          else -> out += DiffLine(DiffMark.ADDED, y[j++])
        }
      }
    }
    a.subList(a.size - tail, a.size).mapTo(out) { DiffLine(DiffMark.SAME, it) }
    return out
  }

  /** The keys above line [at], outermost first: `spec › template › spec › containers › name: web`. */
  private fun where(script: List<DiffLine>, at: Int): String {
    val path = ArrayDeque<String>()
    var depth = depth(script[at].text)
    for (i in at - 1 downTo 0) {
      if (depth == 0) break
      // A removed line is not above a line of the new document, except in a run of removals.
      if (script[i].mark == DiffMark.REMOVED && script[at].mark != DiffMark.REMOVED) continue
      if (script[i].mark == DiffMark.ADDED && script[at].mark == DiffMark.REMOVED) continue
      val d = depth(script[i].text)
      if (d < depth) {
        path.addFirst(script[i].text.trim().removePrefix("- ").removeSuffix(":"))
        depth = d
      }
    }
    return path.joinToString(" › ").ifEmpty { "top" }
  }

  /**
   * How deep a line sits. A list item's dash is written under its key, at the same indent, so
   * the item's first line counts one deeper than the key and one less deep than its other fields.
   */
  private fun depth(line: String): Int {
    val indent = line.indexOfFirst { it != ' ' }.coerceAtLeast(0)
    return if (line.startsWith("-", indent)) indent + 1 else indent
  }

  /** Past this many pairs of differing lines the documents are shown whole, old then new. */
  private const val MAX_CELLS = 4_000_000L
}
