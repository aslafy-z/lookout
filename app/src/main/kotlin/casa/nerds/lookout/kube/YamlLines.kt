package casa.nerds.lookout.kube

/**
 * One line of a YAML text as a page shows it: its [number] from 1, where it [start]s and where
 * it [end]s in the text (the line break left out), how many columns of indent and list dashes
 * [lead] its first other character, the column a part of it that wraps [hang]s at, and whether
 * it is [quiet], told in the secondary text color.
 */
data class YamlLine(val number: Int, val start: Int, val end: Int, val lead: Int, val hang: Int, val quiet: Boolean = false)

/**
 * Lines folded until asked for, by their index: [first] is the line of the key, which stays, and
 * the lines up to [last] hold its value. [keyEnd] is where the key ends in the text, its colon
 * included: a folded line shows that much of itself.
 */
data class YamlFold(val first: Int, val last: Int, val keyEnd: Int)

/**
 * The lines of a YAML [text] [YamlView] wrote, for a page that shows them one by one.
 *
 * Two things of a Kubernetes object are told apart from what a person wrote. What the API server
 * set on it (its `uid`, `resourceVersion`, `generation`, `creationTimestamp`, `selfLink`) is
 * quiet: it is part of the object and is seldom what the YAML is opened for. The manifest
 * `kubectl apply` last sent, kept in an annotation, is quiet and folded once it is long: it
 * repeats the object on one line.
 */
class YamlLines private constructor(val text: String, val lines: List<YamlLine>, val folds: List<YamlFold>) {

  /** The index of the line that holds the character at [offset]. */
  fun at(offset: Int): Int {
    val found = lines.binarySearch { it.start.compareTo(offset) }
    return if (found >= 0) found else (-found - 2).coerceIn(0, lines.lastIndex)
  }

  /** The fold the line at [index] is in. */
  fun fold(index: Int): YamlFold? = folds.firstOrNull { index in it.first..it.last }

  /** The indexes of the lines to show when the folds whose first line is in [open] are open. */
  fun shown(open: Set<Int>): List<Int> {
    val hidden = folds.filter { it.first !in open }
    return lines.indices.filter { i -> hidden.none { i > it.first && i <= it.last } }
  }

  companion object {
    /** A wrapped line keeps this many columns at most for its indent, so a deep one still has room for text. */
    const val MAX_HANG = 24

    fun of(text: String): YamlLines {
      val lines = mutableListOf<YamlLine>()
      val folds = mutableListOf<YamlFold>()
      // Where the walk is in the object: under its `metadata`, then under the `annotations` of it.
      var metadata = false
      var annotations = false
      var fold: YamlFold? = null
      var start = 0
      val last = text.removeSuffix("\n").length
      while (start <= last) {
        val end = text.indexOf('\n', start).let { if (it < 0 || it > last) last else it }
        val indent = (start until end).firstOrNull { text[it] != ' ' }?.minus(start)
        var quiet = false
        if (indent != null) {
          if (indent == 0) metadata = text.startsWith("metadata:", start) && end == start + "metadata:".length
          if (indent <= 2) annotations = metadata && indent == 2 && text.startsWith("annotations:", start + 2) && end == start + 2 + "annotations:".length
          if (indent <= 4) fold = fold?.let { folded(it, lines, folds) }
          if (metadata && indent == 2) quiet = SERVER_SET.any { text.startsWith(it, start + 2) && text.startsWith(":", start + 2 + it.length) }
          if (annotations && indent == 4 && text.startsWith(YamlView.LAST_APPLIED + ":", start + 4)) fold = YamlFold(lines.size, lines.size, start + 4 + YamlView.LAST_APPLIED.length + 1)
        }
        val lead = lead(text, start, end)
        lines += YamlLine(lines.size + 1, start, end, lead ?: 0, lead?.let { (it + 2).coerceAtMost(MAX_HANG) } ?: 0, quiet)
        fold = fold?.copy(last = lines.lastIndex)
        start = end + 1
      }
      fold?.let { folded(it, lines, folds) }
      return YamlLines(text, lines, folds)
    }

    /** Ends [fold] at the lines read so far: kept when what it holds is long, and its lines made quiet. */
    private fun folded(fold: YamlFold, lines: MutableList<YamlLine>, folds: MutableList<YamlFold>): YamlFold? {
      if (fold.last - fold.first + 1 > FOLD_LINES || lines[fold.last].end - lines[fold.first].start > FOLD_CHARS) {
        for (i in fold.first..fold.last) lines[i] = lines[i].copy(quiet = true)
        folds += fold
      }
      return null
    }

    /** The column of the first character that is neither the indent nor the dash of a list item; none on a blank line. */
    private fun lead(text: String, start: Int, end: Int): Int? {
      var i = start
      while (i < end && text[i] == ' ') i++
      if (i == end) return null
      while (i < end && text[i] == '-' && (i + 1 == end || text[i + 1] == ' ')) i = minOf(i + 2, end)
      return i - start
    }

    private val SERVER_SET = listOf("uid", "resourceVersion", "generation", "creationTimestamp", "selfLink")

    /** A value folds when it is longer than this, the size at which a value folds on an Overview. */
    private const val FOLD_LINES = 3
    private const val FOLD_CHARS = 200
  }
}
