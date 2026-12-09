package casa.nerds.lookout.ui.search

/**
 * Names of one kind in a narrow column, where a name is cut in its middle and only its first and
 * last [ends] letters show: two names that would show alike (`arg…ler` for both
 * `argocd-application-controller` and `argocd-applicationset-controller`) drop the start they
 * share, up to where they part, for "…", and are cut at their end: what shows is where they part.
 * Only those names are in the map; the others show whole.
 */
internal fun toldApart(names: Collection<String>, ends: Int = 3): Map<String, String> {
  val distinct = names.distinct()
  val alike = distinct.groupBy { it.take(ends) to it.takeLast(ends) }.values.filter { it.size > 1 }
  return buildMap {
    for (group in alike) {
      for (name in group) {
        val shared = group.filter { it != name }.maxOf { commonPrefix(name, it) }
        if (shared in 1 until name.length) put(name, "…" + name.substring(shared))
      }
    }
  }
}

private fun commonPrefix(a: String, b: String): Int {
  var i = 0
  while (i < a.length && i < b.length && a[i] == b[i]) i++
  return i
}
