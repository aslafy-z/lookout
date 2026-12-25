package casa.nerds.lookout.kube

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
  }
}

/**
 * What the network policies make of the traffic between two apps: [there] and [back], one row
 * for each answer, with that of the names it cannot look up. The [portless] apps declare no port. [admin]
 * says that the cluster has policies of its administrators, which are not among those read.
 */
data class PathReport(val there: List<Entry>, val back: List<Entry>, val portless: List<String>, val admin: Boolean)

/** Reads what [PolicyPaths] needs of two apps. */
object PathReads {
  /**
   * The answer for the apps [a] and [b], from the policies of the kinds [types] in their namespaces and of
   * the whole cluster, and from the [adminTypes] it has. A list that cannot be read fails it all: without it, nothing is certain.
   */
  suspend fun read(client: KubeClient, types: List<ResourceType>, adminTypes: List<ResourceType>, a: PathApp, b: PathApp): PathReport = coroutineScope {
    val namespaces = listOf(a.workload.namespace, b.workload.namespace).distinct()
    val labels = (namespaces + DNS_NAMESPACE).distinct().associateWith { ns -> async { runCatching { labels(client.raw("/api/v1/namespaces/" + ApiPath.segment(ns))) }.getOrNull() } }
    val pods = listOf(a, b).map { app -> async { client.raw("/api/v1/namespaces/${ApiPath.segment(app.workload.namespace)}/pods/${ApiPath.segment(app.pod)}") } }
    val lists =
      types
        .flatMap { t -> if (t.namespaced) namespaces.map { t to it } else listOf(t to null) }
        .map { (t, ns) -> async { client.raw(path(t, ns)).list("items").mapNotNull { (it as? JsonObject)?.let { o -> NetworkPolicies.read(t.group, t.kind, o) } } } }
    val admin = adminTypes.map { t -> async { runCatching { client.raw(path(t, null) + "?limit=1").list("items").isNotEmpty() }.getOrDefault(true) } }
    val dns = async { runCatching { client.raw("/api/v1/namespaces/$DNS_NAMESPACE/pods?limit=50&labelSelector=" + URLEncoder.encode(DNS_PODS, "UTF-8")).list("items") }.getOrNull().orEmpty() }

    val policies = lists.awaitAll().flatten()
    val (from, to) = listOf(a, b).zip(pods.awaitAll()).map { (app, raw) -> checkNotNull(PathEnd.of(raw, labels.getValue(app.workload.namespace).await())) }
    val resolver = resolver(dns.await())?.let { PathEnd.of(it, labels.getValue(DNS_NAMESPACE).await()) }
    fun way(x: PathEnd, xApp: PathApp, y: PathEnd, yApp: PathApp) =
      PolicyPaths.rows(PolicyPaths.between(x, y, policies), xApp.workload.name, yApp.workload.name) + listOfNotNull(resolver?.let { PolicyPaths.dnsRow(x, xApp.workload.name, it, policies) })
    PathReport(
      way(from, a, to, b),
      way(to, b, from, a),
      listOfNotNull(b.workload.name.takeIf { to.ports.isEmpty() }, a.workload.name.takeIf { from.ports.isEmpty() }),
      admin.awaitAll().any { it },
    )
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
