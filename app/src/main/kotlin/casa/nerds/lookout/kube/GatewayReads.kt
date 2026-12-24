package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.GatewayPages.GROUP
import casa.nerds.lookout.kube.GatewayPages.Obj
import casa.nerds.lookout.kube.GatewayPages.Related
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the page of an object of the Gateway API reads besides it, once, with the page: a route's
 * parent Gateways, the ReferenceGrants of the namespaces it points into, what answers behind its
 * Services and, for an HTTPRoute, the others of the cluster; a Gateway's routes of every kind, the
 * grants of the namespaces of its certificates and what their Secrets hold; a ReferenceGrant's
 * routes and Gateways of the namespaces it lets in. Each kind is read at the version [VersionOf]
 * gives, and not at all when the cluster serves it at none Lookout knows. A read that fails is
 * left out; a parent Gateway that fails is kept with why, for the page to say.
 */
object GatewayReads {

  /** How each kind is listed, by kind. */
  private val PLURALS = mapOf("Gateway" to "gateways", "ReferenceGrant" to "referencegrants") + GatewayPages.ROUTE_KINDS.associateWith { it.lowercase() + "s" }

  suspend fun related(client: KubeClient, kind: String, obj: JsonObject, versionOf: VersionOf): Related = coroutineScope {
    val ns = (obj["metadata"] as? JsonObject)?.text("namespace")
    when (kind) {
      in GatewayPages.ROUTE_KINDS -> {
        val gateways = async { parents(client, obj, ns, versionOf) }
        val grants = async { grants(client, GatewayPages.crossRefs(kind, obj).map { it.toNamespace }, versionOf) }
        val behind = async { Backends.read(client, GatewayPages.route(kind, obj).entries.mapNotNull { it.target }, versionOf) }
        val others = async { if (kind == "HTTPRoute") lists(client, listOf(kind to null), versionOf) else null }
        val (read, unread) = gateways.await()
        Related(gateways = read, grants = grants.await(), unread = unread, behind = behind.await(), routes = others.await())
      }
      "Gateway" -> {
        val routes = async { lists(client, GatewayPages.ROUTE_KINDS.map { it to null }, versionOf) }
        val grants = async { grants(client, GatewayPages.crossRefs(kind, obj).map { it.toNamespace }, versionOf) }
        val held = async { HostTls.read(client, GatewayPages.served(obj)) }
        Related(routes = routes.await(), grants = grants.await(), held = held.await())
      }
      "ReferenceGrant" -> {
        // The kinds and namespaces it lets in that Lookout can read: routes and Gateways.
        val from =
          (obj["spec"] as? JsonObject)?.array("from").orEmpty().mapNotNull { f ->
            val o = f as? JsonObject ?: return@mapNotNull null
            val k = o.text("kind")?.takeIf { it in PLURALS && o.text("group") == GROUP } ?: return@mapNotNull null
            k to o.text("namespace")
          }
        Related(routes = lists(client, from.distinct(), versionOf))
      }
      else -> Related()
    }
  }

  /** Where [kind] is listed in [namespace] (all of them when null), at the version Lookout knows that the cluster serves; null when it serves none. */
  private suspend fun listPath(kind: String, namespace: String?, versionOf: VersionOf): String? {
    val version = versionOf(GROUP, kind) ?: return null
    return KubeClient.collection("/apis/$GROUP/$version", PLURALS.getValue(kind), namespace)
  }

  /** The Gateways [route] names as parents that could be read, and those that could not with why. */
  private suspend fun parents(client: KubeClient, route: JsonObject, ns: String?, versionOf: VersionOf): Pair<List<JsonObject>, List<Pair<String, Throwable>>> = coroutineScope {
    val version = versionOf(GROUP, "Gateway") ?: return@coroutineScope emptyList<JsonObject>() to emptyList()
    val gateway = ResourceType("Gateway", GROUP, version, "gateways", namespaced = true)
    val reads =
      (route["spec"] as? JsonObject)?.array("parentRefs").orEmpty()
        .mapNotNull { it as? JsonObject }
        .filter { (it.text("kind") ?: "Gateway") == "Gateway" && (it.text("group") ?: GROUP) == GROUP }
        .mapNotNull { ref -> ref.text("name")?.let { (ref.text("namespace") ?: ns) to it } }
        .distinct()
        .map { (namespace, name) -> async { "$namespace/$name" to runCatching { client.raw(gateway.path(namespace, name)) } } }
        .awaitAll()
    reads.mapNotNull { it.second.getOrNull() } to reads.mapNotNull { (name, read) -> read.exceptionOrNull()?.let { name to it } }
  }

  /** The ReferenceGrants of each of [namespaces], null for one whose grants could not be read; empty when grants are not served at a version Lookout knows. */
  private suspend fun grants(client: KubeClient, namespaces: List<String>, versionOf: VersionOf): Map<String, List<JsonObject>?> = coroutineScope {
    if (versionOf(GROUP, "ReferenceGrant") == null) return@coroutineScope emptyMap()
    namespaces.distinct().map { n -> n to async { runCatching { items(client.raw(listPath("ReferenceGrant", n, versionOf)!!)) }.getOrNull() } }.associate { (n, read) -> n to read.await() }
  }

  /** The objects of each kind of [lists] in its namespace (all when null), with their kind; null when none could be read. */
  private suspend fun lists(client: KubeClient, lists: List<Pair<String, String?>>, versionOf: VersionOf): List<Obj>? = coroutineScope {
    val paths = lists.mapNotNull { (kind, namespace) -> listPath(kind, namespace, versionOf)?.let { kind to it } }
    if (paths.isEmpty()) return@coroutineScope null
    val read = paths.map { (kind, path) -> async { runCatching { items(client.raw(path)).map { Obj(kind, it) } }.getOrNull() } }.awaitAll()
    if (read.all { it == null }) null else read.filterNotNull().flatten()
  }

  private fun items(list: JsonObject): List<JsonObject> = list.array("items").mapNotNull { it as? JsonObject }

  private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
}
