package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.CaStatus
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleObject
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.ScaleUpWord
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The [status] Cluster Autoscaler publishes in [namespace], null when it has none that reads, and when it was [written]. */
data class AutoscalerRead(val namespace: String, val status: CaStatus?, val written: Instant?)

/** Cluster Autoscaler silent or unhealthy, and its node groups in backoff, from the status it publishes; null for one found without a status. */
object ClusterAutoscalerModule : IntegrationModule<AutoscalerRead?> {
  private const val AUTOSCALER = "ClusterAutoscaler"
  private const val GROUP = "NodeGroup"
  private const val SILENT = "Silent"
  private const val UNHEALTHY = "Unhealthy"

  /** What the Deployment that runs it holds in its name, its image or its labels. */
  private const val RUNS = "cluster-autoscaler"

  override val kind = IntegrationKind.CLUSTER_AUTOSCALER

  override val known =
    listOf(Known(IntegrationPages.AUTOSCALING, "ProvisioningRequest", listOf("v1")), Known(IntegrationPages.AUTOSCALING, "CapacityBuffer", listOf("v1beta1")))

  /** Its status is one ConfigMap, read by its name. */
  override val lists = emptySet<Listed>()

  override val watched = emptyMap<String, Set<String>>()

  /** Pods wait for what it launches. */
  override val pace = ReadPace.PODS

  override val reasonClass = "autoscaler"

  override fun reasonClass(kind: String): String = if (kind == GROUP) "node-group" else reasonClass

  override val removalTaint = "ToBeDeletedByClusterAutoscaler"

  override fun scaleUp(reason: String, message: String): ScaleUpWord? = ClusterAutoscalerEvents.said(reason, message)

  override fun named(kind: String): Txt = if (kind == GROUP) txt(R.string.now_where_node_group) else raw("")

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): AutoscalerRead? = read(kube, versionOf, SharedLists.None)

  override suspend fun read(kube: KubeClient, versionOf: VersionOf, shared: SharedLists): AutoscalerRead? {
    val namespace = shared.found().firstOrNull { it.kind == kind }?.namespace ?: return null
    val map = kube.raw("/api/v1/namespaces/$namespace/configmaps/${ClusterAutoscaler.STATUS}")
    val status = ClusterAutoscaler.status(map)
    return AutoscalerRead(namespace, status, ClusterAutoscaler.written(map, status))
  }

  override fun problems(read: AutoscalerRead?, now: Instant): List<AttentionItem.OfModule> {
    val namespace = read?.namespace ?: return emptyList()
    if (ClusterAutoscaler.silent(read.written, now))
      return listOf(item(AUTOSCALER, namespace, NAME, txt(R.string.now_autoscaler_silent), SILENT, failing = true).copy(event = ModuleEvent(txt(R.string.now_autoscaler_silent_for), read.written.toString(), lasting = true)))
    val status = read.status ?: return emptyList()
    val unhealthy = status.cluster.health == UNHEALTHY
    val said = listOf(txt(R.string.now_autoscaler_unhealthy), raw(ClusterAutoscaler.nodesLine(status.cluster.counts))).joined("\n")
    return listOfNotNull(item(AUTOSCALER, namespace, NAME, said, UNHEALTHY).takeIf { unhealthy }) +
      status.groups.filter { it.backoff }.map { g ->
        val cloud = listOfNotNull(g.backoffCode, g.backoffMessage).joinToString(": ").ifEmpty { null }
        item(GROUP, namespace, g.name, listOfNotNull(txt(R.string.now_node_group_backoff), cloud?.let(::raw)).joined("\n"), g.backoffCode ?: reasonClass(GROUP))
      }
  }

  private const val NAME = "cluster-autoscaler"

  private fun item(kind: String, namespace: String, name: String, message: Txt, trouble: String, failing: Boolean = false) =
    AttentionItem.OfModule(this.kind, kind, "", namespace, name, message, failing, trouble, opens = page(namespace))

  private fun page(namespace: String) = ModuleObject("ConfigMap", "", namespace, ClusterAutoscaler.STATUS)

  /** Its node groups healthy and not in backoff of all, else, with no group, its state in the words of its page. */
  override fun tile(read: AutoscalerRead?): ModuleTile? = tile(read, Instant.now())

  internal fun tile(read: AutoscalerRead?, now: Instant): ModuleTile? {
    if (read == null) return null
    val groups = read.status?.groups.orEmpty()
    val value =
      when {
        groups.isNotEmpty() -> raw("${groups.count { it.health != UNHEALTHY && !it.backoff }}/${groups.size}")
        ClusterAutoscaler.silent(read.written, now) -> txt(R.string.ca_state_silent)
        read.status?.state == "Initializing" -> txt(R.string.ca_state_initializing)
        read.status?.cluster?.health == "Healthy" -> txt(R.string.state_healthy)
        read.status?.cluster?.health == UNHEALTHY -> txt(R.string.ca_state_unhealthy)
        else -> null
      }
    return ModuleTile(value, plural(R.plurals.now_tile_node_groups, groups.size), page(read.namespace))
  }

  /** The ConfigMap it keeps its status in, with a link to the Deployment that runs it, in its namespace. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    val namespace = of.namespace
    if (of.kind != "ConfigMap" || of.group.isNotEmpty() || of.name != ClusterAutoscaler.STATUS || namespace == null) return@coroutineScope null
    val deployment = async { deploymentIn(namespace, kube) }
    val map = of.json()
    ClusterAutoscaler.status(map)?.let { ClusterAutoscaler.page(map, it, deployment.await()) }
  }

  /** The first Deployment of [namespace] that names Cluster Autoscaler, in its name or anywhere in it; null when they cannot be listed. */
  private suspend fun deploymentIn(namespace: String, kube: KubeClient): String? =
    try {
      kube.raw("/apis/apps/v1/namespaces/$namespace/deployments").list("items").map { it.text("metadata", "name").orEmpty() to it.toString() }.firstOrNull { (name, text) -> RUNS in name || RUNS in text }?.first
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != IntegrationPages.AUTOSCALING -> null
      kind == "ProvisioningRequest" -> IntegrationPages.provisioningRequest(obj)
      kind == "CapacityBuffer" -> IntegrationPages.capacityBuffer(obj)
      else -> null
    }

  override fun groupTitle(trouble: String): Int = R.string.now_group_node_groups
}
