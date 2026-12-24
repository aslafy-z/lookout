package casa.nerds.lookout.ui.search

import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.ReadWord
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchQuery

/** The filter of [query] the cursor was put in: the [values] it could have instead, and how many objects the query finds [without] it. */
data class TouchedFilter(val query: String, val range: IntRange, val values: List<ValueChoice>, val without: Int) {
  val token: String
    get() = query.substring(range)

  /** `ns:` of `ns:shop`, `app=` of `app=web`. */
  val name: String
    get() = if ('=' in token) token.substringBefore('=') + "=" else token.substringBefore(':') + ":"

  /** [query] with [value] in place of the filter, or with the filter taken out when null; ready for more unless nothing is left. */
  fun replaced(value: String?): String {
    val words = listOf(query.substring(0, range.first).trim(), value.orEmpty(), query.substring(range.last + 1).trim()).filter { it.isNotEmpty() }
    return if (words.isEmpty()) "" else words.joinToString(" ") + " "
  }

  /** The [values] that hold something and are near the one written, none when that one is a value too. */
  private fun closest(): List<ValueChoice> {
    val written = token.removePrefix(name)
    val real = if (name == "kind:") Search.kindFor(written) != null else name !in NAMES || values.any { it.name.equals(written, ignoreCase = true) }
    return if (real) emptyList() else ValueChoices.near(values.filter { it.count > 0 }, written) { v -> if (name == "kind:") Search.kindFor(v.name) ?: v.name else v.name }
  }

  companion object {
    /**
     * The filter of [q] a tap put the cursor in, at [cursor]. At the end of the query one is about
     * to type more, so nothing is touched there. A filter of several words, a kind with a name and
     * those of the Talos side are changed as text. [kept] gives what a query finds.
     */
    fun of(q: String, cursor: Int?, all: List<IndexedObject>, used: (String, String) -> Double, kept: (SearchQuery) -> List<IndexedObject>): TouchedFilter? {
      if (cursor == null || cursor >= q.length || Search.parse(q).talos != null) return null
      val range = Search.words(q).firstOrNull { it.role == ReadWord.Role.FILTER && cursor in it.range.first..it.range.last + 1 }?.range ?: return null
      val token = q.substring(range)
      val label = token.substringBefore('=').takeIf { '=' in token && ',' !in token && !token.startsWith("-") }
      val prefix = CHANGED.firstOrNull { token.startsWith(it) }
      if (label == null && prefix == null) return null
      val touched = TouchedFilter(q, range, emptyList(), 0)
      val found = kept(Search.parse(touched.replaced(null)))
      val values =
        when {
          label != null -> counted(found.mapNotNull { it.labels[label] }) { "$label=$it" }
          prefix == "kind:" -> counted(found.map { it.kind }) { Search.withKind("", it).trim() }
          else -> ValueChoices.of(touched.name, "", all, found) { used(touched.name, it) }
        }
      return touched.copy(values = values, without = found.size)
    }

    /**
     * The filters of [q], which finds nothing, that keep out what the rest of it finds, in their
     * order: [without] one, how many objects, 0 for a filter alone, whose rest is everything. The
     * [values] are those of these objects near the one written, when the cluster has no such value.
     */
    fun emptying(q: String, all: List<IndexedObject>, kept: (SearchQuery) -> List<IndexedObject>): List<TouchedFilter> =
      Search.words(q)
        .filter { it.role == ReadWord.Role.FILTER }
        .mapNotNull { of(q, it.range.first, all, { _, _ -> 0.0 }, kept) }
        .map { it.copy(values = it.closest(), without = if (it.replaced(null).isEmpty()) 0 else it.without) }
        .filter { it.without > 0 || it.values.isNotEmpty() }

    /** Each of [values] once, the most frequent first. */
    private fun counted(values: List<String>, token: (String) -> String): List<ValueChoice> =
      values.groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }).map { (value, count) -> ValueChoice(token(value), count) }

    /** The filters whose value is a name of the cluster. */
    private val NAMES = listOf("ns:", "on:", "pool:")

    /** The filters of one word a tap changes or takes out, besides the labels. */
    private val CHANGED = listOf("ns:", "on:", "pool:", "kind:", "is:failing", "is:broken", "of:", "uses:")
  }
}
