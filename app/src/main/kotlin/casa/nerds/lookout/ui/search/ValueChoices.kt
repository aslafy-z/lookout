package casa.nerds.lookout.ui.search

import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Typos

/** A value the page offers for the filter being typed: [token] is the filter whole (`ns:media`), [count] what the rest of the query finds in it. */
data class ValueChoice(val token: String, val count: Int) {
  val filter: String
    get() = token.substringBefore(':') + ":"

  val name: String
    get() = token.substringAfter(':')
}

/** The values of `ns:`, `on:` and `pool:` to pick from while one is typed. */
internal object ValueChoices {
  /**
   * The values of [filter] in the index [all] that hold [typed], else those near it, those that start with it first,
   * then by name, the ones with none of the objects [kept] by the rest of the query last. The [FIRST] of them most [used] lead when they have any. None
   * once [typed] is one of them: the page then lists what it finds.
   */
  fun of(filter: String, typed: String, all: List<IndexedObject>, kept: List<IndexedObject>, used: (String) -> Double = { 0.0 }): List<ValueChoice> {
    val value: (IndexedObject) -> String? =
      when (filter) {
        "ns:" -> { o -> o.namespace }
        "on:" -> { o -> o.node.takeIf { o.kind == "Pod" } }
        "pool:" -> { o -> o.pool }
        else -> return emptyList()
      }
    val own = if (filter == "ns:") "Namespace" else "Node"
    val names = all.mapNotNullTo(HashSet(), value)
    if (filter != "pool:") all.forEach { if (it.kind == own) names += it.name }
    if (names.any { it.equals(typed, ignoreCase = true) }) return emptyList()
    val counts = kept.mapNotNull(value).groupingBy { it }.eachCount()
    val choices = near(names, typed) { it }
      .map { ValueChoice(filter + it, counts[it] ?: 0) }
      .sortedWith(compareBy({ it.count == 0 }, { !it.name.startsWith(typed, ignoreCase = true) }, { it.name }))
    val first = choices.map { it to used(it.name) }.filter { (choice, use) -> use > 0 && choice.count > 0 }.sortedByDescending { it.second }.take(FIRST).map { it.first }
    return first + (choices - first.toSet())
  }

  /** Those of [values] whose [name] holds [typed], or that are near it when none does: a value typed with a mistake. */
  fun <T> near(values: Collection<T>, typed: String, name: (T) -> String): List<T> {
    val typos = Typos(typed.lowercase())
    return values.filter { name(it).contains(typed, ignoreCase = true) }.ifEmpty { values.filter { typos.find(name(it).lowercase()) != null } }
  }

  private const val FIRST = 3
}
