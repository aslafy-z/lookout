package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.MonitoringReads
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.MonitoringContext
import casa.nerds.lookout.kube.MonitoringPages
import casa.nerds.lookout.kube.NamespaceScope
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WorkloadPods
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** What the page of an object of the monitoring operators reads around it: its [context] and, for a server, the [pods] that run it. */
internal class Around(val context: MonitoringContext, val pods: WorkloadPods? = null)

internal object MonitoringAround {
  /**
   * What is around [obj], the object [of]. A monitor reads what its selector picks and the
   * targets of the scrapers; a server the objects it may select, its pods and its claims; a
   * VMAlertmanager the same; a VMAuth its VMUsers. A read that fails leaves its part out.
   */
  suspend fun read(of: PageObject, obj: JsonObject, kube: KubeClient, versionOf: VersionOf): Around = coroutineScope {
    val group = of.group
    val kind = of.kind
    val ns = of.namespace
    if (Monitoring.SCRAPE_KINDS[group]?.contains(kind) == true) {
      val report = async { runCatching { MonitoringReads.report(kube, MonitoringReads.scrapers(kube, versionOf, of.found)) }.getOrNull() }
      val picked =
        async {
          val selects = Monitoring.selects(kind) ?: return@async null
          val selector = LabelSelectors.query(obj.at("spec", "selector"))
          runCatching {
              val candidates =
                when (selects) {
                  "Node" -> MonitoringReads.selected(kube, "/api/v1/nodes", selector)
                  else -> {
                    val plural = if (selects == "Service") "services" else "pods"
                    when (val scope = Monitoring.scope(obj)) {
                      is NamespaceScope.Own -> MonitoringReads.selected(kube, KubeClient.collection("/api/v1", plural, scope.namespace), selector)
                      is NamespaceScope.Named -> scope.names.flatMap { n -> runCatching { MonitoringReads.selected(kube, KubeClient.collection("/api/v1", plural, n), selector) }.getOrDefault(emptyList()) }
                      NamespaceScope.Any -> kube.access.list(Listed("", plural)) { n -> MonitoringReads.selected(kube, KubeClient.collection("/api/v1", plural, n), selector) }
                    }
                  }
                }
              MonitoringPages.picked(obj, kind, candidates)
            }
            .getOrNull()
        }
      return@coroutineScope Around(MonitoringContext(picked = picked.await(), report = report.await()))
    }
    if (group == Monitoring.PROMETHEUS && MonitoringPages.selectors(kind).isNotEmpty()) {
      val selector = MonitoringPages.podSelector(kind, obj)
      val pods = async { if (ns == null) null else WorkloadPods.readOrNone { kube.listPods(ns, selector).items } }
      val claims = async { if (ns == null) emptyList() else runCatching { MonitoringReads.selected(kube, "/api/v1/namespaces/$ns/persistentvolumeclaims", selector).mapNotNull { it.text("metadata", "name") }.sorted() }.getOrDefault(emptyList()) }
      val namespaces = async { MonitoringReads.namespaceLabels(kube) }
      val candidates = MonitoringPages.selectors(kind).map { (k, _, _) -> async { k to runCatching { MonitoringReads.list(kube, versionOf, group, k) }.getOrDefault(emptyList()) } }.awaitAll().toMap()
      val running = pods.await()
      val version = running?.pods?.firstNotNullOfOrNull { it.metadata.labels["app.kubernetes.io/version"] }?.let { if (it.startsWith("v")) it else "v$it" }
      return@coroutineScope Around(MonitoringContext(selections = MonitoringPages.selections(kind, obj, candidates, namespaces.await()), claims = claims.await(), runningVersion = version), running)
    }
    if (group == Monitoring.VM && kind == "VMAlertmanager") {
      val selector = MonitoringPages.vmAlertmanagerPods(obj)
      val pods = async { if (ns == null) null else WorkloadPods.readOrNone { kube.listPods(ns, selector).items } }
      val claims = async { if (ns == null) emptyList() else runCatching { MonitoringReads.selected(kube, "/api/v1/namespaces/$ns/persistentvolumeclaims", selector).mapNotNull { it.text("metadata", "name") }.sorted() }.getOrDefault(emptyList()) }
      val configs = async { runCatching { MonitoringReads.list(kube, versionOf, group, "VMAlertmanagerConfig") }.getOrDefault(emptyList()) }
      val running = pods.await()
      val version = running?.pods?.firstNotNullOfOrNull { p -> p.spec.containers.firstOrNull { it.name == "alertmanager" }?.image?.substringAfterLast(':', "")?.ifEmpty { null } }
      return@coroutineScope Around(MonitoringContext(selections = listOf(MonitoringPages.vmAlertmanagerSelection(obj, configs.await(), MonitoringReads.namespaceLabels(kube))), claims = claims.await(), runningVersion = version), running)
    }
    if (group == Monitoring.VM && kind == "VMAuth") {
      val users = async { runCatching { MonitoringReads.list(kube, versionOf, group, "VMUser") }.getOrDefault(emptyList()) }
      return@coroutineScope Around(MonitoringContext(selections = listOf(MonitoringPages.vmAuthSelection(obj, users.await(), MonitoringReads.namespaceLabels(kube)))))
    }
    Around(MonitoringContext())
  }
}
