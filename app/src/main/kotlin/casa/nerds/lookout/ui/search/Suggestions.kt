package casa.nerds.lookout.ui.search

import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.ui.objects.CreateStart

internal const val TALOS_TOKEN = Search.TALOS
internal const val KUBERNETES_TOKEN = Search.KUBERNETES
internal const val POOL_TOKEN = "pool:"

/** Filters a query can start with, in the order the suggestion bar offers them. */
internal val FILTERS = listOf("kind:", TALOS_TOKEN, KUBERNETES_TOKEN, "ns:", "on:", POOL_TOKEN, "is:failing", "app=")

/** What finds nothing beside `pool:`, which keeps machines alone: they are on no machine, in no namespace, and never marked failing. */
private val NOT_OF_MACHINES = listOf("ns:", "on:", "is:failing")

/** The word of [query] being typed: its last, empty after a space. */
internal fun typedWord(query: String): String = if (query.isEmpty() || query.last().isWhitespace()) "" else query.takeLastWhile { !it.isWhitespace() }

/**
 * What the bar above the keyboard offers for [query]: the [completions] of the word being typed,
 * else the filters the query does not hold yet, the ones that word starts first (`n` puts `ns:`
 * first), then the label keys it may start ([labels], as `key=`). `is:talos` and `is:kubernetes` tell apart what a search found on both sides: they are
 * offered while its results are [mixed], or once the word starts one, on a cluster with [talos].
 * `pool:` and the filters that find nothing beside it are not offered together.
 * Keyboards may capitalize the first letter.
 */
internal fun suggestions(query: String, completions: List<String>, talos: Boolean, pools: Boolean, mixed: Boolean = false, labels: List<String> = emptyList()): List<String> {
  if (completions.isNotEmpty()) return completions
  // A Talos type has no namespace, machine or pool to filter by: only its name is left to say.
  if (query.contains(TALOS_TOKEN, ignoreCase = true)) return listOf("kind:").filter { !query.contains(it, ignoreCase = true) }
  val word = typedWord(query)
  val sides = listOf(TALOS_TOKEN, KUBERNETES_TOKEN)
  val told = sides.any { query.contains(it, ignoreCase = true) }
  fun side(token: String) = talos && !told && (mixed || (word.isNotEmpty() && token.startsWith(word, ignoreCase = true)))
  val apart = if (query.contains(POOL_TOKEN, ignoreCase = true)) NOT_OF_MACHINES else if (NOT_OF_MACHINES.any { query.contains(it, ignoreCase = true) }) listOf(POOL_TOKEN) else emptyList()
  val offered = FILTERS.filter { !query.contains(it, ignoreCase = true) && it !in apart && (it !in sides || side(it)) && (it != POOL_TOKEN || pools) }
  if (word.isEmpty()) return offered
  val (started, others) = offered.partition { it.startsWith(word, ignoreCase = true) }
  return (started + labels + others).distinct()
}

/**
 * How the bar writes [token], one of [offered] for [query]. A label takes a whole bar, so what is
 * typed is not repeated: a value goes without its key, and a key without its domain once the
 * domain is being typed (`app.kube`) and every key offered has that one.
 */
internal fun chipText(token: String, query: String, offered: List<String>): String {
  val word = typedWord(query)
  if ('=' in word && token.startsWith(word.substringBefore('=') + "=", ignoreCase = true)) return token.substringAfter('=')
  val domain = token.substringBefore('/', "") + "/"
  val alone = '.' in word && token.endsWith('=') && domain.length > 1 && offered.all { !it.endsWith('=') || '/' !in it || it.startsWith(domain) }
  return if (alone) token.removePrefix(domain) else token
}

/**
 * [query] once [token] is picked from the bar. A completion takes the place of the word being
 * typed (`ns:mon` for `ns:monitoring`), and so does a filter that word starts (`kin` for `kind:`);
 * any other filter goes after it. A finished `key:value` is followed by a space for the next
 * word; a bare `key:` or `key=` is not, its value comes next.
 */
internal fun pick(query: String, token: String): String {
  val word = typedWord(query)
  val replaces = word.isNotEmpty() && (token !in FILTERS || token.startsWith(word, ignoreCase = true))
  val before = if (replaces) query.dropLast(word.length) else if (query.isEmpty() || query.last().isWhitespace()) query else "$query "
  val gap = if (token.endsWith(':') || token.endsWith('=')) "" else " "
  return before + token + gap
}

/**
 * What Create starts from over the list of [query]: nothing named on the browse page, else the one
 * kind, the one namespace, or both that the list is of. Over what a name finds, the kind is asked,
 * the one named or those of the objects [found] first. Null for any other list: what fails, runs
 * on a machine or is owned is not where an object is made.
 */
internal fun createStart(query: String, found: List<String> = emptyList()): CreateStart? {
  if (query.isBlank()) return CreateStart("search", null)
  val q = Search.parse(query)
  if (q != Search.parse("").copy(text = q.text, words = q.words, kind = q.kind, namespace = q.namespace)) return null
  if (q.text.isEmpty()) return CreateStart("search ${q.kind} ${q.namespace}", q.namespace, q.kind)
  return CreateStart("search null ${q.namespace}", q.namespace, near = (listOfNotNull(q.kind) + found).distinct().take(NEAR))
}

/** How many kinds of what was found go before the others. */
private const val NEAR = 3
