package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.ApiServices
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterDns
import casa.nerds.lookout.kube.ControlPlane
import casa.nerds.lookout.kube.Leases
import casa.nerds.lookout.kube.SigningRequests
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw

/**
 * The line under the name of an item of Now: its kind, then its namespace. It is at the same
 * place on every row, so an eye goes down the names or the kinds, and what is wrong has the
 * lines under it. Null for an item whose title or state already says what it is (a node, etcd).
 */
internal fun whereOf(item: AttentionItem): Txt? =
  when (item) {
    is AttentionItem.FailingWorkload -> of(item.workload)
    is AttentionItem.Unschedulable -> of(item.workload)
    is AttentionItem.StuckDeletion -> of(item.workload)
    is AttentionItem.StuckStarting -> of(item.workload)
    is AttentionItem.NotReadyWorkload -> of(item.workload)
    is AttentionItem.ShortWorkload -> of(item.workload)
    is AttentionItem.EvictedAgain -> of(item.workload)
    is AttentionItem.RestartsAgain -> of(item.workload)
    is AttentionItem.FailedJob -> line("Job", item.namespace)
    is AttentionItem.FailingCronJob -> line("CronJob", item.namespace)
    is AttentionItem.MissedRuns -> line("CronJob", item.namespace)
    is AttentionItem.EndlessRuns -> line("CronJob", item.namespace)
    is AttentionItem.PendingClaim -> line(CLAIM, item.namespace)
    is AttentionItem.LostClaim -> line(CLAIM, item.namespace)
    is AttentionItem.LeavingClaim -> line(CLAIM, item.namespace)
    is AttentionItem.VolumeLeft -> line("PersistentVolume", item.namespace)
    is AttentionItem.VolumeFilling -> line(CLAIM, item.namespace)
    is AttentionItem.Webhook -> raw(item.kind)
    is AttentionItem.ApiDown -> raw(ApiServices.KIND)
    is AttentionItem.NoControl -> line(Leases.KIND, ControlPlane.NAMESPACE)
    is AttentionItem.NoDns -> line("Service", ClusterDns.NAMESPACE)
    is AttentionItem.StuckNamespace -> raw("Namespace")
    is AttentionItem.WaitingRequest -> raw(SigningRequests.KIND)
    is AttentionItem.StuckAutoscaler -> line("HorizontalPodAutoscaler", item.namespace)
    is AttentionItem.NoAddress -> line("Service", item.namespace)
    is AttentionItem.NotReadyObject -> line(item.kind, item.namespace)
    is AttentionItem.OfModule ->
      if (item.title != null) null
      else IntegrationModules.of(item.integration).let { m -> listOfNotNull(m?.named(item.kind) ?: raw(item.kind), if (m?.placed == false) null else item.namespace.ifEmpty { item.place }.takeIf { it.isNotEmpty() }?.let(::raw)).filter { it != raw("") }.joined(SEPARATOR) }
    is AttentionItem.NodeNotReady,
    is AttentionItem.NodePressure,
    is AttentionItem.NodeCordoned,
    is AttentionItem.NodeClosed,
    is TalosItem,
    is AttentionItem.Alert,
    is AttentionItem.AlertRules,
    is AttentionItem.KubeconfigCertificate -> null
    is AttentionItem.ServerCertificate -> null
    is AttentionItem.ClocksApart -> null
  }

private fun of(workload: WorkloadRef) = line(workload.kind, workload.namespace)

private fun line(kind: String, namespace: String): Txt = raw(listOf(kind, namespace).filter { it.isNotEmpty() }.joinToString(SEPARATOR))

private const val CLAIM = "PersistentVolumeClaim"
private const val SEPARATOR = " · "
