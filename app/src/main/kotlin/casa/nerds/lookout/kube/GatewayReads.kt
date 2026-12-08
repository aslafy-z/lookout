package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.GatewayPages.Obj
import casa.nerds.lookout.kube.GatewayPages.Related
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What the page of an object of the Gateway API reads besides it, once, with the page: a route's
 * parent Gateways and the ReferenceGrants of the namespaces it points into; a Gateway's routes of
 * every kind and the grants of the namespaces of its certificates; a ReferenceGrant's routes and
 * Gateways of the namespaces it lets in. [types] are the kinds of the group in the versions their
 * pages know, as the cluster serves them; a kind missing there is not read. A read that fails is
 * left out.
 */
object GatewayReads {

  suspend fun related(client: KubeClient, kind: String, obj: JsonObject, types: Map<String, ResourceType>): Related = coroutineScope {
    val ns = (obj["metadata"] as? JsonObject)?.text("namespace")
    when (kind) {
      in GatewayPages.ROUTE_KINDS -> {
        val gateways = async { parents(client, obj, ns, types["Gateway"]) }
        val grants = async { grants(client, GatewayPages.crossRefs(kind, obj).map { it.toNamespace }, types["ReferenceGrant"]) }
        Related(gateways = gateways.await(), grants = grants.await())
      }
      "Gateway" -> {
        val routes = async { lists(client, GatewayPages.ROUTE_KINDS.mapNotNull { k -> types[k]?.let { k to it.listPath(null) } }) }
        val grants = async { grants(client, GatewayPages.crossRefs(kind, obj).map { it.toNamespace }, types["ReferenceGrant"]) }
        Related(routes = routes.await(), grants = grants.await())
      }
      "ReferenceGrant" -> {
        // The kinds and namespaces it lets in that Lookout can read: routes and Gateways.
        val from =
          (obj["spec"] as? JsonObject)?.array("from").orEmpty().mapNotNull { f ->
            val o = f as? JsonObject ?: return@mapNotNull null
            val k = o.text("kind") ?: return@mapNotNull null
            if (o.text("group") != GatewayPages.GROUP) return@mapNotNull null
            types[k]?.let { k to it.listPath(o.text("namespace")) }
          }
        Related(routes = lists(client, from.distinct()))
      }
      else -> Related()
    }
  }

  /** The Gateways [route] names as parents, read in [type]. */
  private suspend fun parents(client: KubeClient, route: JsonObject, ns: String?, type: ResourceType?): List<JsonObject> = coroutineScope {
    if (type == null) return@coroutineScope emptyList()
    (route["spec"] as? JsonObject)?.array("parentRefs").orEmpty()
      .mapNotNull { it as? JsonObject }
      .filter { (it.text("kind") ?: "Gateway") == "Gateway" && (it.text("group") ?: GatewayPages.GROUP) == GatewayPages.GROUP }
      .mapNotNull { ref -> ref.text("name")?.let { (ref.text("namespace") ?: ns) to it } }
      .distinct()
      .map { (namespace, name) -> async { runCatching { client.raw(type.path(namespace, name)) }.getOrNull() } }
      .mapNotNull { it.await() }
  }

  /** The ReferenceGrants of each of [namespaces], null for one whose grants could not be read; empty when grants are not served in a known version. */
  private suspend fun grants(client: KubeClient, namespaces: List<String>, type: ResourceType?): Map<String, List<JsonObject>?> = coroutineScope {
    if (type == null) return@coroutineScope emptyMap()
    namespaces.distinct().map { n -> n to async { runCatching { items(client.raw(type.listPath(n))) }.getOrNull() } }.associate { (n, read) -> n to read.await() }
  }

  /** The objects of each list of [paths] (a kind and where it is listed) with their kind; null when every read failed. */
  private suspend fun lists(client: KubeClient, paths: List<Pair<String, String>>): List<Obj>? = coroutineScope {
    if (paths.isEmpty()) return@coroutineScope null
    val read = paths.map { (k, path) -> async { runCatching { items(client.raw(path)).map { Obj(k, it) } }.getOrNull() } }.awaitAll()
    if (read.all { it == null }) null else read.filterNotNull().flatten()
  }

  private fun items(list: JsonObject): List<JsonObject> = list.array("items").mapNotNull { it as? JsonObject }

  private fun JsonObject.array(key: String): List<kotlinx.serialization.json.JsonElement> = (this[key] as? JsonArray).orEmpty()

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
