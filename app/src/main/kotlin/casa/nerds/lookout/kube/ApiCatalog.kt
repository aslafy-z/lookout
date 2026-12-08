package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One kind the cluster serves and lists, with what people type for it. [type] is in the most
 * preferred version that serves the kind; [versions] are all those that serve it, most preferred
 * first.
 */
data class ApiKind(val type: ResourceType, val singular: String, val shortNames: List<String>, val versions: List<String> = listOf(type.version)) {
  val kind: String
    get() = type.kind

  /** Built in to Lookout's index; every other kind is read on demand. */
  val builtIn: Boolean
    get() = ResourceTypes.forKind(type.kind)?.group == type.group

  /** `certificates.cert-manager.io`, as kubectl names it. */
  val fullName: String
    get() = if (type.group.isEmpty()) type.plural else "${type.plural}.${type.group}"
}

/**
 * Every listable kind of a cluster, from API discovery. A cluster with hundreds of CRDs is fine:
 * the catalog is read in one or two calls and kept, and objects of a custom kind are only read
 * when someone asks for that kind.
 */
class ApiCatalog(val kinds: List<ApiKind>) {
  private val byWord: Map<String, List<ApiKind>> =
    kinds
      .flatMap { k -> (listOf(k.kind.lowercase(), k.type.plural, k.singular, k.fullName) + k.shortNames).distinct().map { it to k } }
      .groupBy({ it.first }, { it.second })

  /**
   * The kind a word names: a kind, plural, singular or short name, or `plural.group`. A word that
   * names kinds of several groups prefers the built-in one, then the shortest group.
   */
  fun resolve(word: String): ApiKind? = byWord[word.lowercase()]?.sortedWith(compareByDescending<ApiKind> { it.builtIn }.thenBy { it.type.group.length })?.firstOrNull()

  /** The kind [word] names (kind, plural, singular or short name, any case) in [group] when given. */
  fun resolve(word: String, group: String?): ApiKind? =
    if (group == null) resolve(word) else byWord[word.lowercase()]?.firstOrNull { it.type.group == group }

  /** The kind of an object, by its group when known. */
  fun find(kind: String, group: String?): ApiKind? =
    kinds.filter { it.kind == kind && (group == null || it.type.group == group) }.sortedWith(compareByDescending<ApiKind> { it.builtIn }.thenBy { it.type.group.length }).firstOrNull()

  /** Kinds whose names start with [typed], for completion: built-in first, then by name. */
  fun matching(typed: String): List<ApiKind> {
    val t = typed.lowercase()
    return kinds
      .filter { k -> t.isEmpty() || k.kind.lowercase().startsWith(t) || k.type.plural.startsWith(t) || k.shortNames.any { it.startsWith(t) } || k.type.group.startsWith(t) }
      .sortedWith(compareByDescending<ApiKind> { it.builtIn }.thenBy { it.kind }.thenBy { it.type.group })
  }

  /** What to type to get [kind] back from [resolve]: the short kind name when it is unambiguous. */
  fun token(kind: ApiKind): String {
    val short = if (kind.builtIn) Search.short(kind.kind) else kind.kind.lowercase()
    return if (resolve(short) == kind) short else kind.fullName
  }

  companion object {
    /** Accept header for aggregated discovery: every group and resource in one answer. */
    const val AGGREGATED = "application/json;g=apidiscovery.k8s.io;v=v2;as=APIGroupDiscoveryList,application/json;g=apidiscovery.k8s.io;v=v2beta1;as=APIGroupDiscoveryList,application/json"

    /**
     * Kinds from an aggregated discovery answer (APIGroupDiscoveryList) of `/api` or `/apis`.
     * A kind served in several versions of its group is listed once, in the first of them (the
     * group's preferred version when it serves the kind), with every version that serves it; a
     * kind only an older version serves (a route of the Gateway API still in alpha) is listed
     * too. Returns null for any other answer, so the caller can fall back to per-group
     * discovery.
     */
    fun fromAggregated(doc: JsonObject): List<ApiKind>? {
      if (doc.str("kind") != "APIGroupDiscoveryList") return null
      return merged(
        doc.arr("items").mapNotNull { it as? JsonObject }.flatMap { group ->
          val name = (group["metadata"] as? JsonObject)?.str("name").orEmpty()
          // Versions come most preferred first.
          group.arr("versions").mapNotNull { it as? JsonObject }.flatMap { version ->
            val v = version.str("version") ?: return@flatMap emptyList()
            version.arr("resources").mapNotNull { it as? JsonObject }.mapNotNull { r ->
              val plural = r.str("resource") ?: return@mapNotNull null
              val kind = (r["responseKind"] as? JsonObject)?.str("kind") ?: return@mapNotNull null
              if ("list" !in r.arr("verbs").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }) return@mapNotNull null
              ApiKind(
                ResourceType(kind, name, v, plural, namespaced = r.str("scope") == "Namespaced"),
                singular = r.str("singularResource") ?: kind.lowercase(),
                shortNames = r.arr("shortNames").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
              )
            }
          }
        }
      )
    }

    /** [kinds] read version by version, most preferred first, as one entry per kind of a group with every version that serves it. */
    fun merged(kinds: List<ApiKind>): List<ApiKind> =
      kinds.groupBy { it.type.group to it.kind }.values.map { same -> same.first().copy(versions = same.map { it.type.version }.distinct()) }

    /** Kinds of one APIResourceList (`/apis/<group>/<version>`), skipping subresources. */
    fun fromResourceList(group: String, version: String, doc: JsonObject): List<ApiKind> =
      doc.arr("resources").mapNotNull { it as? JsonObject }.mapNotNull { r ->
        val plural = r.str("name")?.takeIf { '/' !in it } ?: return@mapNotNull null
        val kind = r.str("kind") ?: return@mapNotNull null
        if ("list" !in r.arr("verbs").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }) return@mapNotNull null
        ApiKind(
          ResourceType(kind, group, version, plural, namespaced = (r["namespaced"] as? JsonPrimitive)?.contentOrNull == "true"),
          singular = r.str("singularName")?.ifEmpty { null } ?: kind.lowercase(),
          shortNames = r.arr("shortNames").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        )
      }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.arr(key: String) = (this[key] as? JsonArray).orEmpty()
  }
}
