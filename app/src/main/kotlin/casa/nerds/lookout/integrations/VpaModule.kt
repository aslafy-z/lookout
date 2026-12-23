package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleObject
import casa.nerds.lookout.kube.OomKill
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The VerticalPodAutoscalers, and the pods of their namespaces that may tell of a kill. */
data class VpaLists(val vpas: List<JsonObject>, val pods: List<KubePod>)

/** The workloads with a container killed for memory below the target of their VerticalPodAutoscaler. */
object VpaModule : IntegrationModule<VpaLists> {
  override val kind = IntegrationKind.VERTICAL_POD_AUTOSCALER

  /** Its pods come from the shared pod list, which Now reads anyway. */
  override val lists = setOf(Listed(Vpas.GROUP, Vpas.PLURAL))

  /** None: its items are about workloads, and say nothing of a VPA that is broken. */
  override val watched = emptyMap<String, Set<String>>()

  override val reasonClass = "oom-below-target"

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

  override fun groupTitle(trouble: String): Int = R.string.now_group_oom_below_target
}
