package casa.nerds.lookout.kube

import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One kind the cluster serves and lists, with what people type for it. [type] is at the
 * preferred version of its group, or the first one that serves the kind when the preferred one
 * does not; [versions] are every version that serves it, in the group's order of preference;
 * [creates] says the server takes new objects of it; [resizes] that one takes other requests and
 * limits as it runs, a pod since Kubernetes 1.33; [status] that its controller writes a status
 * of its own, apart from what a person writes. [categories] are the names that list it with
 * others, as `kubectl get all` does.
 */
data class ApiKind(val type: ResourceType, val singular: String, val shortNames: List<String>, val versions: List<String> = listOf(type.version), val creates: Boolean = true, val resizes: Boolean = false, val status: Boolean = true, val categories: List<String> = emptyList()) {
  val kind: String
    get() = type.kind

  /** One of the kinds of Kubernetes Lookout knows, which wins over another group's kind of the same name. */
  val builtIn: Boolean
    get() = ResourceTypes.forKind(type.kind)?.group == type.group

  /** In the search index; every other kind is read when a search names it. */
  val indexed: Boolean
    get() = builtIn && type.kind in ResourceTypes.indexed

  /** In a group of Kubernetes itself, which wins over a CRD's kind of the same name (Calico's NetworkPolicy). */
  val kubernetes: Boolean
    get() = type.group.isEmpty() || type.group.endsWith(".k8s.io")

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
  /** The kinds [OtherKinds] has nothing to read of while this catalog stands, by [ApiKind.fullName]. */
  internal val quiet: MutableSet<String> = ConcurrentHashMap.newKeySet()

  private val byWord: Map<String, List<ApiKind>> =
    kinds
      .flatMap { k -> (listOf(k.kind.lowercase(), k.type.plural, k.singular, k.fullName) + k.shortNames).distinct().map { it to k } }
      .groupBy({ it.first }, { it.second })

  /**
   * The kind a word names: a kind, plural, singular or short name, or `plural.group`. A word that
   * names kinds of several groups prefers the built-in one, then the shortest group.
   */
  fun resolve(word: String): ApiKind? = byWord[word.lowercase()]?.sortedWith(compareByDescending<ApiKind> { it.builtIn }.thenByDescending { it.kubernetes }.thenBy { it.type.group.length })?.firstOrNull()

  /** The kind [word] names (kind, plural, singular or short name, any case) in [group] when given. */
  fun resolve(word: String, group: String?): ApiKind? =
    if (group == null) resolve(word) else byWord[word.lowercase()]?.firstOrNull { it.type.group == group }

  /** The kind of an object, by its group when known. */
  fun find(kind: String, group: String?): ApiKind? =
    kinds.filter { it.kind == kind && (group == null || it.type.group == group) }.sortedWith(compareByDescending<ApiKind> { it.builtIn }.thenByDescending { it.kubernetes }.thenBy { it.type.group.length }).firstOrNull()

  /**
   * The version of [kind] in [group] Lookout's designed code reads: the newest one it knows
   * ([KnownVersions]) that the cluster serves, or null.
   */
  fun version(group: String, kind: String): String? = KnownVersions.pick(group, kind, kinds.firstOrNull { it.kind == kind && it.type.group == group }?.versions.orEmpty())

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
     * Kinds from an aggregated discovery answer (APIGroupDiscoveryList) of `/api` or `/apis`,
     * each with every version that serves it. Returns null for any other answer, so the caller
     * can fall back to per-group discovery.
     */
    fun fromAggregated(doc: JsonObject): List<ApiKind>? {
      if (doc.str("kind") != "APIGroupDiscoveryList") return null
      return doc.arr("items").mapNotNull { it as? JsonObject }.flatMap { group ->
        val name = (group["metadata"] as? JsonObject)?.str("name").orEmpty()
        // Versions come in the group's order of preference.
        merged(
          group.arr("versions").mapNotNull { it as? JsonObject }.mapNotNull { version ->
            val v = version.str("version") ?: return@mapNotNull null
            version.arr("resources").mapNotNull { it as? JsonObject }.mapNotNull { r ->
              val plural = r.str("resource") ?: return@mapNotNull null
              val kind = (r["responseKind"] as? JsonObject)?.str("kind") ?: return@mapNotNull null
              val verbs = r.arr("verbs").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
              if ("list" !in verbs) return@mapNotNull null
              ApiKind(
                ResourceType(kind, name, v, plural, namespaced = r.str("scope") == "Namespaced"),
                singular = r.str("singularResource") ?: kind.lowercase(),
                shortNames = r.arr("shortNames").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                creates = "create" in verbs,
                resizes = r.arr("subresources").any { (it as? JsonObject)?.str("subresource") == RESIZE },
                status = r.arr("subresources").any { (it as? JsonObject)?.str("subresource") == STATUS },
                categories = r.arr("categories").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
              )
            }
          }
        )
      }
    }

    /** The kinds of one group from its versions, preferred first: one per kind, as the first version that serves it has it, with every version that does. */
    fun merged(versions: List<List<ApiKind>>): List<ApiKind> =
      versions.flatten().groupBy { it.kind }.values.map { same -> same.first().copy(versions = same.map { it.type.version }.distinct()) }

    /** Kinds of one APIResourceList (`/apis/<group>/<version>`), skipping subresources. */
    fun fromResourceList(group: String, version: String, doc: JsonObject): List<ApiKind> {
      val resources = doc.arr("resources").mapNotNull { it as? JsonObject }
      val names = resources.mapNotNull { it.str("name") }.toSet()
      return resources.mapNotNull { r ->
        val plural = r.str("name")?.takeIf { '/' !in it } ?: return@mapNotNull null
        val kind = r.str("kind") ?: return@mapNotNull null
        val verbs = r.arr("verbs").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if ("list" !in verbs) return@mapNotNull null
        ApiKind(
          ResourceType(kind, group, version, plural, namespaced = (r["namespaced"] as? JsonPrimitive)?.contentOrNull == "true"),
          singular = r.str("singularName")?.ifEmpty { null } ?: kind.lowercase(),
          shortNames = r.arr("shortNames").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
          creates = "create" in verbs,
          resizes = "$plural/$RESIZE" in names,
          status = "$plural/$STATUS" in names,
          categories = r.arr("categories").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        )
      }
    }

    private const val RESIZE = "resize"
    private const val STATUS = "status"

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.arr(key: String) = (this[key] as? JsonArray).orEmpty()
  }
}
