package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Which HTTPRoute answers a request that two of them match the same: the one created first, then
 * the first by namespace and name. The Gateway API asks this of every gateway.
 */
internal object RouteOrder {
  /** What older routes take of a rule: who they are ([by]), the requests they take ([what]), and whether that is [all] the rule asks for. */
  data class Taken(val by: List<Ref>, val what: List<String>, val all: Boolean)

  /** The requests one match of a rule takes on one host, null for any. */
  private data class Asked(val host: String?, val method: String?, val pathType: String, val path: String, val headers: Set<Triple<String, String, String>>, val query: Set<Triple<String, String, String>>) {
    val shown: String
      get() = (listOfNotNull(method, (host ?: "*") + path) + asked(headers) + asked(query).map { "?$it" }).joinToString(" ")

    private fun asked(fields: Set<Triple<String, String, String>>) = fields.map { (name, type, value) -> RouteRules.asked(name, type, value) }.sorted()
  }

  /**
   * What the [others] take of each rule of the HTTPRoute [route], in the order of its rules; null
   * for a rule that keeps all it asks for. Another counts when its gateways accepted it and it is
   * attached wherever [route] is: a redirect on the HTTP listener takes nothing from the HTTPS one.
   */
  fun taken(route: JsonObject, others: List<JsonObject>): List<Taken?> {
    val before = others.filter { isBefore(it, route) && covers(it, route) && !GatewayPages.going(it) && GatewayPages.accepted(it) }.sortedWith(ORDER)
    val first = HashMap<Asked, Ref>()
    for (other in before) {
      val ref = Ref("HTTPRoute", namespace(other), name(other), GatewayPages.GROUP)
      for (ask in other.list("spec", "rules").flatMap { asked(other, it) }) if (ask !in first) first[ask] = ref
    }
    return route.list("spec", "rules").map { rule ->
      val mine = asked(route, rule)
      val lost = mine.mapNotNull { a -> first[a]?.let { a to it } }
      if (lost.isEmpty()) null else Taken(lost.map { it.second }.distinct(), lost.map { it.first.shown }.distinct(), all = lost.size == mine.size)
    }
  }

  private val ORDER = compareBy<JsonObject>({ created(it) }, { "${namespace(it)}/${name(it)}" })

  private fun isBefore(other: JsonObject, route: JsonObject): Boolean = created(other) != null && created(route) != null && ORDER.compare(other, route) < 0

  /** Whether [other] is attached to every listener [route] is attached to. */
  private fun covers(other: JsonObject, route: JsonObject): Boolean {
    val theirs = other.list("spec", "parentRefs")
    return route.list("spec", "parentRefs").all { ref ->
      theirs.any { t -> parent(t, other) == parent(ref, route) && PLACE.all { field -> t.text(field).let { it == null || it == ref.text(field) } } }
    }
  }

  private val PLACE = listOf("sectionName", "port")

  private fun parent(ref: JsonElement, of: JsonObject): List<String?> = listOf(ref.text("group") ?: GatewayPages.GROUP, ref.text("kind") ?: "Gateway", ref.text("namespace") ?: namespace(of), ref.text("name"))

  /** Each match of [rule] on each host of [route]. A rule without a match takes every path. */
  private fun asked(route: JsonObject, rule: JsonElement): Set<Asked> {
    val hosts = route.list("spec", "hostnames").mapNotNull { it.text()?.lowercase() }.ifEmpty { listOf(null) }
    val matches = rule.list("matches").ifEmpty { listOf(null) }
    return hosts.flatMapTo(LinkedHashSet()) { host ->
      matches.map { m ->
        val type = m.text("path", "type") ?: PREFIX
        val path = m.text("path", "value") ?: "/"
        Asked(host, m.text("method"), type, if (type == PREFIX) path.trimEnd('/').ifEmpty { "/" } else path, m.list("headers").mapTo(HashSet()) { named(it, it.text("name").orEmpty().lowercase()) }, m.list("queryParams").mapTo(HashSet()) { named(it, it.text("name").orEmpty()) })
      }
    }
  }

  private const val PREFIX = "PathPrefix"

  private fun named(match: JsonElement, name: String) = Triple(name, match.text("type") ?: "Exact", match.text("value").orEmpty())

  private fun created(route: JsonObject): Instant? = route.text("metadata", "creationTimestamp")?.let { runCatching { Instant.parse(it) }.getOrNull() }

  private fun namespace(route: JsonObject): String = route.text("metadata", "namespace").orEmpty()

  private fun name(route: JsonObject): String = route.text("metadata", "name").orEmpty()
}
