package casa.nerds.lookout.store

import kotlin.math.pow
import kotlinx.serialization.Serializable

/** How much an object was opened: its [weight] as of [at] (epoch milliseconds), which halves every two weeks. */
@Serializable data class Use(val weight: Double, val at: Long)

/**
 * What the person opens in one cluster, by kind, namespace and name, to put what they use often
 * before its likes. An object counts as used from its second opening on, and stops once it is
 * left alone for a few weeks.
 */
class Uses(val all: Map<String, Use> = emptyMap(), private val now: Long = 0) {
  private val weights: Map<String, Double> by lazy { all.mapValues { (_, use) -> faded(use, now) } }
  private val kinds: Map<String, Double> by lazy { summed { (kind, _, _) -> kind } }
  private val namespaces: Map<String, Double> by lazy { summed { (_, namespace, _) -> namespace } }

  /** How much the object is used; 0 when it is not enough to count. */
  fun of(kind: String, namespace: String?, name: String): Double = counting(weights[key(kind, namespace, name)])

  /** How much the objects of [kind] are used, together. */
  fun ofKind(kind: String): Double = counting(kinds[kind])

  /** How much the namespace [name] is used: what was opened in it, and its own page. */
  fun ofNamespace(name: String): Double = counting((namespaces[name] ?: 0.0) + (weights[key("Namespace", null, name)] ?: 0.0))

  /** These with one more opening at [now]. A page opened again within the hour, by Back or from its log, is the same visit. */
  fun opened(kind: String, namespace: String?, name: String, now: Long): Uses {
    val key = key(kind, namespace, name)
    val last = all[key]
    if (last != null && now - last.at in 0 until VISIT_MS) return Uses(all, now)
    val next = all + (key to Use((last?.let { faded(it, now) } ?: 0.0) + 1, now))
    return Uses(if (next.size <= MOST) next else next.entries.sortedByDescending { faded(it.value, now) }.take(MOST).associate { it.toPair() }, now)
  }

  private fun summed(part: (List<String>) -> String): Map<String, Double> =
    weights.entries.groupingBy { part(it.key.split('/', limit = 3)) }.fold(0.0) { sum, e -> sum + e.value }

  companion object {
    val NONE = Uses()

    private const val HALF_MS = 14 * 24 * 3_600_000.0
    private const val VISIT_MS = 3_600_000L

    /** Two openings within about a week. */
    private const val COUNTS_FROM = 1.7

    /** The objects kept for a cluster: past it, the least used go. */
    private const val MOST = 200

    private fun key(kind: String, namespace: String?, name: String) = "$kind/${namespace.orEmpty()}/$name"

    private fun faded(use: Use, now: Long): Double = use.weight * 0.5.pow((now - use.at).coerceAtLeast(0) / HALF_MS)

    private fun counting(weight: Double?): Double = weight?.takeIf { it >= COUNTS_FROM } ?: 0.0
  }
}
