package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleObject
import casa.nerds.lookout.kube.OomKill
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.kube.WorkloadPods
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The VerticalPodAutoscalers, and the pods of their namespaces that may tell of a kill. */
data class VpaLists(val vpas: List<JsonObject>, val pods: List<KubePod>)

/** The workloads with a container killed for memory below the target of their VerticalPodAutoscaler. */
object VpaModule : IntegrationModule<VpaLists> {
  override val kind = IntegrationKind.VERTICAL_POD_AUTOSCALER

  override val known = listOf(Known(Vpas.GROUP, Vpas.KIND, listOf("v1")))

  /** Its pods come from the shared pod list, which Now reads anyway. */
  override val lists = setOf(Listed(Vpas.GROUP, Vpas.PLURAL))

  /** None: its items are about workloads, and say nothing of a VPA that is broken. */
  override val watched = emptyMap<String, Set<String>>()

  override val reasonClass = "oom-below-target"

  /** The kinds of workload whose page looks for a VPA. */
  private val SIZED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet")

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): VpaLists = read(kube, versionOf, SharedLists.None)

  /** Pods are read whole only in the namespaces of a VPA, and of those only where the shared pod lines, when read, show a restart. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf, shared: SharedLists): VpaLists {
    val vpas = IntegrationReads.listed(kube, versionOf, Vpas.GROUP, Vpas.KIND, Vpas.PLURAL)
    val restarted = shared.pods?.filter { it.restarts > 0 }?.mapTo(HashSet()) { it.namespace }
    val namespaces = vpas.map { Attention.named(it).first }.filter { it.isNotEmpty() && (restarted == null || it in restarted) }.distinct()
    // A namespace refuses its pods only where the pods are refused across the cluster, which already keeps Now from calling the cluster quiet.
    val pods = coroutineScope { namespaces.map { ns -> async { runCatching { kube.listPods(ns).items }.getOrDefault(emptyList()) } }.awaitAll() }.flatten()
    return VpaLists(vpas, pods)
  }

  override fun problems(read: VpaLists, now: Instant): List<AttentionItem.OfModule> = Vpas.oomKilled(read.vpas, read.pods, now).map(::item)

  /** The item of [kill]: about the workload, it opens the VPA that says what the workload needs. */
  internal fun item(kill: OomKill): AttentionItem.OfModule =
    AttentionItem.OfModule(
      kind,
      kill.kind,
      group = "",
      kill.namespace,
      kill.workload,
      txt(if (kill.limit) R.string.now_vpa_oom_limit else R.string.now_vpa_oom_request, kill.below, kill.target),
      failing = false,
      trouble = reasonClass,
      opens = ModuleObject(Vpas.KIND, Vpas.GROUP, kill.namespace, kill.vpa),
      event = ModuleEvent(raw("${kill.container} OOMKilled"), kill.killedAt),
    )

  /** A VPA compares its targets with the pods of its workload, and looks for an HPA that fights it. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    val namespace = of.namespace
    if (of.group != Vpas.GROUP || of.kind != Vpas.KIND || namespace == null) return@coroutineScope null
    val pods = async { WorkloadPods.readOrNone { kube.listPods(namespace).items } }
    val autoscalers = async { orNone { kube.raw("/apis/autoscaling/v2/namespaces/$namespace/horizontalpodautoscalers") } }
    val vpa = of.json()
    val target = Vpas.target(vpa)
    val read = pods.await()
    Vpas.page(vpa, read.pods.orEmpty().filter { p -> target != null && p.workload.kind == target.kind && p.workload.name == target.name }, autoscalers.await())?.copy(podsRefused = read.refused)
  }

  /** The VPA of a workload; a cluster without one, or that does not let them be listed, has none. */
  override suspend fun guard(of: PageObject, kube: KubeClient, versionOf: VersionOf): WorkloadGuard? {
    val namespace = of.namespace
    if (of.group != "apps" || of.kind !in SIZED || namespace == null) return null
    val version = versionOf(Vpas.GROUP, Vpas.KIND) ?: return null
    val vpa = Vpas.targeting(orNone { kube.raw(Vpas.listPath(namespace, version)) }, of.kind, of.name) ?: return null
    return WorkloadGuard { workloadPods, autoscalers -> Vpas.row(vpa, workloadPods, autoscalers) }
  }

  /** The items [ask] answers, none when it fails. */
  private suspend fun orNone(ask: suspend () -> JsonObject): List<JsonObject> =
    try {
      ask().list("items").filterIsInstance<JsonObject>()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      emptyList()
    }

  override fun groupTitle(trouble: String): Int = R.string.now_group_oom_below_target
}
