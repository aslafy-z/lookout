package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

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
    is AttentionItem.FailedJob -> line("Job", item.namespace)
    is AttentionItem.FailingCronJob -> line("CronJob", item.namespace)
    is AttentionItem.PendingClaim -> line(CLAIM, item.namespace)
    is AttentionItem.VolumeFilling -> line(CLAIM, item.namespace)
    is AttentionItem.OomBelowTarget -> line(item.kind, item.namespace)
    is AttentionItem.Scrape -> line(item.kind, item.namespace)
    is AttentionItem.Webhook -> raw(item.kind)
    is AttentionItem.OfModule -> line(item.kind, item.namespace)
    is AttentionItem.Flux -> line("Flux ${item.kind}", item.namespace)
    is AttentionItem.Velero -> line("Velero ${item.kind}", item.namespace)
    is AttentionItem.Kopiur -> line("Kopiur ${item.kind}", item.namespace)
    is AttentionItem.Certificate -> line("Certificate", item.namespace)
    is AttentionItem.Database -> listOf(txt(R.string.now_where_database), raw(item.namespace)).joined(SEPARATOR)
    is AttentionItem.HelmRelease -> listOf(txt(R.string.now_where_helm), raw(item.namespace)).joined(SEPARATOR)
    is AttentionItem.GitOpsApp,
    is AttentionItem.ArgoUnderWay -> txt(R.string.now_argo_app)
    is AttentionItem.NodePool -> raw("Karpenter NodePool")
    is AttentionItem.NodeClaim -> line("Karpenter NodeClaim", item.nodePool.orEmpty())
    is AttentionItem.NodeGroupBackoff -> txt(R.string.now_where_node_group)
    is AttentionItem.ClusterAutoscaler -> raw(item.namespace)
    is AttentionItem.NodeNotReady,
    is AttentionItem.NodePressure,
    is AttentionItem.NodeCordoned,
    is AttentionItem.TalosServices,
    is AttentionItem.TalosTime,
    is AttentionItem.TalosStage,
    is AttentionItem.TalosDrift,
    is AttentionItem.Etcd,
    is AttentionItem.Alert,
    is AttentionItem.AlertRules,
    is AttentionItem.Storage,
    is AttentionItem.KubeconfigCertificate -> null
  }

private fun of(workload: WorkloadRef) = line(workload.kind, workload.namespace)

private fun line(kind: String, namespace: String): Txt = raw(listOf(kind, namespace).filter { it.isNotEmpty() }.joinToString(SEPARATOR))

private const val CLAIM = "PersistentVolumeClaim"
private const val SEPARATOR = " · "
