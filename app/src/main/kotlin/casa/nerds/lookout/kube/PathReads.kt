package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** An app, and the one of its pods looked at for all of them. */
data class PathApp(val workload: WorkloadRef, val pod: String) {
  companion object {
    /** The apps of [pods] by namespace and name, those of [near] first, less [but]: each with the pod that is the best off. */
    fun of(pods: List<PodSummary>, near: String, but: WorkloadRef): List<PathApp> =
      pods
        .filter { it.state != PodState.DONE }
        .groupBy { it.asPod().workload }
        // A static pod is its machine's own, on its network.
        .filterKeys { it != but && it.kind != "Node" }
        .map { (workload, of) -> PathApp(workload, of.minBy { it.state }.name) }
        .sortedWith(compareBy({ it.workload.namespace != near }, { it.workload.namespace }, { it.workload.name }, { it.workload.kind }))

    /** Those of [apps] whose namespace, name or kind holds each word of [typed]. */
    fun matching(apps: List<PathApp>, typed: String): List<PathApp> {
      val words = typed.trim().lowercase().split(' ', '/').filter { it.isNotEmpty() }
      return apps.filter { a -> words.all { it in a.workload.namespace || it in a.workload.name || it in a.workload.kind.lowercase() } }
    }

    /** The app of the only one of [pods] that answers on [ip], with that pod: those on the network of their machine share its address. */
    fun at(pods: List<PodSummary>, ip: String): PathApp? = pods.filter { it.ip == ip && it.state != PodState.DONE }.singleOrNull()?.let { PathApp(it.asPod().workload, it.name) }
  }
}

/**
 * What the network policies make of the traffic between two apps: [there] and [back], one row
 * for each answer, with that of the names it cannot look up. The [portless] apps declare no port. [admin]
 * says that the cluster has policies of its administrators, which are not among those read.
 */
data class PathReport(val there: List<Entry>, val back: List<Entry>, val portless: List<String>, val admin: Boolean)

/** Reads what [PolicyPaths] needs of an app, and of the other end. */
object PathReads {
  /**
   * The answer for the apps [a] and [b], from the policies of the kinds [types] in their namespaces and of
   * the whole cluster, and from the [adminTypes] it has. A list that cannot be read fails it all: without it, nothing is certain.
   */
  suspend fun read(client: KubeClient, types: List<ResourceType>, adminTypes: List<ResourceType>, a: PathApp, b: PathApp): PathReport {
    val read = common(client, types, adminTypes, listOf(a, b))
    val (from, to) = read.ends
    fun way(x: PathEnd, xApp: PathApp, y: PathEnd, yApp: PathApp) =
      PolicyPaths.rows(PolicyPaths.between(x, y, read.policies), xApp.workload.name, yApp.workload.name) + listOfNotNull(read.resolver?.let { PolicyPaths.dnsRow(x, xApp.workload.name, it, read.policies) })
    return PathReport(
      way(from, a, to, b),
      way(to, b, from, a),
      listOfNotNull(b.workload.name.takeIf { to.ports.isEmpty() }, a.workload.name.takeIf { from.ports.isEmpty() }),
      read.admin,
    )
  }

  /**
   * The answer for [app] and an address [to] outside the cluster. The address of a Service gives that Service alone, and a name the
   * cluster serves its route: where Cilium replaces kube-proxy, such a connection goes to the pods behind it before the policies are read.
   */
  suspend fun read(client: KubeClient, types: List<ResourceType>, adminTypes: List<ResourceType>, app: PathApp, to: Outside, versionOf: VersionOf): PathReport = coroutineScope {
    val own = async { common(client, types, adminTypes, listOf(app)) }
    val services = async { if (to.isIp) runCatching { client.listServices(null) }.getOrNull().orEmpty() else emptyList() }
    val machines = async { if (to.isIp) runCatching { client.raw("/api/v1/nodes").list("items").flatMap { it.list("status", "addresses") }.mapNotNull { it.text("address") } }.getOrNull() else null }
    val hosts = async { if (to.isIp) emptyList() else runCatching { Carriers.read(Carried.HOST, client, versionOf) }.getOrNull().orEmpty() }
    services.await().firstOrNull { to.host in it.addresses }?.let { s ->
      own.cancel()
      machines.cancel()
      hosts.cancel()
      return@coroutineScope PathReport(listOf(Entry("${s.namespace}/${s.name}", txt(R.string.netpath_service), target = Ref("Service", s.namespace, s.name), look = true)), emptyList(), emptyList(), admin = false)
    }
    val address = to.copy(machine = machines.await()?.contains(to.host))
    val read = own.await()
    val from = read.ends.single()
    val name = app.workload.name
    val named = PolicyPaths.nameRow(from, name, address, read.resolver, read.policies)
    val outside = PolicyPaths.rows(listOf(PolicyPaths.toOutside(from, address, read.policies)), name, to.host) + listOfNotNull(named)
    Carriers.serving(hosts.await(), to.host)?.let { found ->
      val route = found.obj
      val served = Entry(listOfNotNull(route.namespace, route.name).joinToString("/"), txt(R.string.netpath_served), target = Ref(route.kind, route.namespace, route.name, route.group), look = true)
      // A name under a wildcard may well be served elsewhere. Of the others only the DNS counts: without its answer there is no connection.
      val rest = if (found.via.orEmpty().startsWith("*")) outside else listOfNotNull(named?.takeIf { it.ok == false })
      return@coroutineScope PathReport(listOf(served) + rest, emptyList(), emptyList(), read.admin)
    }
    PathReport(outside, emptyList(), emptyList(), read.admin)
  }

  /** The [policies] that may hold the [ends], which are the pods of the apps asked for, a pod that answers the names of the cluster, and whether its administrators have policies of their own. */
  private class Common(val policies: List<Policy>, val ends: List<PathEnd>, val resolver: PathEnd?, val admin: Boolean)

  private suspend fun common(client: KubeClient, types: List<ResourceType>, adminTypes: List<ResourceType>, apps: List<PathApp>): Common = coroutineScope {
    val namespaces = apps.map { it.workload.namespace }.distinct()
    val labels = (namespaces + DNS_NAMESPACE).distinct().associateWith { ns -> async { runCatching { labels(client.raw("/api/v1/namespaces/" + ApiPath.segment(ns))) }.getOrNull() } }
    val pods = apps.map { app -> async { client.raw("/api/v1/namespaces/${ApiPath.segment(app.workload.namespace)}/pods/${ApiPath.segment(app.pod)}") } }
    val lists =
      types
        .flatMap { t -> if (t.namespaced) namespaces.map { t to it } else listOf(t to null) }
        .map { (t, ns) -> async { client.raw(path(t, ns)).list("items").mapNotNull { (it as? JsonObject)?.let { o -> NetworkPolicies.read(t.group, t.kind, o) } } } }
    val admin = adminTypes.map { t -> async { runCatching { client.raw(path(t, null) + "?limit=1").list("items").isNotEmpty() }.getOrDefault(true) } }
    val dns = async { runCatching { client.raw("/api/v1/namespaces/$DNS_NAMESPACE/pods?limit=50&labelSelector=" + URLEncoder.encode(DNS_PODS, "UTF-8")).list("items") }.getOrNull().orEmpty() }

    val policies = lists.awaitAll().flatten()
    val ends = apps.zip(pods.awaitAll()).map { (app, raw) -> checkNotNull(PathEnd.of(raw, labels.getValue(app.workload.namespace).await())) }
    val resolver = resolver(dns.await())?.let { PathEnd.of(it, labels.getValue(DNS_NAMESPACE).await()) }
    Common(policies, ends, resolver, admin.awaitAll().any { it })
  }

  private fun path(type: ResourceType, namespace: String?) = KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, namespace)

  private fun labels(namespace: JsonObject): Map<String, String> = (namespace.at("metadata", "labels") as? JsonObject).orEmpty().mapValues { it.value.text().orEmpty() }

  /** A pod that answers the names of the cluster; none where a cache on each machine answers in its place, which no policy on pods holds. */
  private fun resolver(pods: List<JsonElement>): JsonObject? = pods.takeIf { all -> all.none { it.text("metadata", "labels", DNS_LABEL) == DNS_CACHE } }?.firstOrNull() as? JsonObject

  private const val DNS_NAMESPACE = "kube-system"
  private const val DNS_LABEL = "k8s-app"
  private const val DNS_CACHE = "node-local-dns"
  private const val DNS_PODS = "$DNS_LABEL in (kube-dns,$DNS_CACHE)"
}
