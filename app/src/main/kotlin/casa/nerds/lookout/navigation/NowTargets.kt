package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.talos.FleetHealth

/**
 * The page an item of Now opens: what it is about. [cluster] is the key of the cluster in use,
 * whose page shows the certificate of its kubeconfig; null when there is none to open.
 */
fun AttentionItem.target(cluster: String?): NavKey? =
  when (this) {
    is AttentionItem.FailingWorkload -> ObjectKey(workload.kind, workload.namespace, workload.name)
    is AttentionItem.NodePool -> ObjectKey("NodePool", null, name, Karpenter.GROUP)
    is AttentionItem.NodeClaim -> ObjectKey("NodeClaim", null, name, Karpenter.GROUP)
    is AttentionItem.ClusterAutoscaler -> ObjectKey("ConfigMap", namespace, ClusterAutoscaler.STATUS)
    is AttentionItem.NodeGroupBackoff -> ObjectKey("ConfigMap", namespace, ClusterAutoscaler.STATUS)
    // One alert opens on its page; several of one name on the list, which groups them by name.
    is AttentionItem.Alert -> instances.singleOrNull()?.let { AlertKey(it.fingerprint) } ?: AlertsKey
    is AttentionItem.FailedJob -> ObjectKey("Job", namespace, name)
    is AttentionItem.FailingCronJob -> ObjectKey("CronJob", namespace, name)
    is AttentionItem.NodeNotReady -> MachineKey(null, node.metadata.name)
    is AttentionItem.NodePressure -> MachineKey(null, node)
    is AttentionItem.NodeCordoned -> MachineKey(null, node)
    is AttentionItem.StuckDeletion -> ObjectKey("Pod", workload.namespace, pods.first())
    is AttentionItem.StuckStarting -> ObjectKey("Pod", workload.namespace, pods.first())
    is AttentionItem.NotReadyWorkload -> if (pods.size == 1) ObjectKey("Pod", workload.namespace, pods.first()) else ObjectKey(workload.kind, workload.namespace, workload.name)
    is AttentionItem.ShortWorkload -> ObjectKey(workload.kind, workload.namespace, workload.name)
    is AttentionItem.PendingClaim -> ObjectKey("PersistentVolumeClaim", namespace, name)
    is AttentionItem.VolumeFilling -> ObjectKey("PersistentVolumeClaim", namespace, name)
    is AttentionItem.TalosServices -> MachineKey(node, machine)
    is AttentionItem.TalosTime -> MachineKey(node, machine)
    is AttentionItem.TalosStage -> MachineKey(node, machine)
    is AttentionItem.TalosDrift -> TalosFleetKey(FleetHealth.VERSION)
    is AttentionItem.Etcd -> EtcdKey(node)
    is AttentionItem.Flux -> ObjectKey(kind, namespace, name, IntegrationPages.fluxGroup(kind))
    is AttentionItem.Velero -> ObjectKey(kind, namespace, name, VeleroPages.GROUP)
    is AttentionItem.Crossplane -> ObjectKey(kind, namespace.ifEmpty { null }, name, group)
    is AttentionItem.Kopiur -> ObjectKey(kind, namespace.ifEmpty { null }, name, KopiurPages.GROUP)
    is AttentionItem.HelmRelease -> HelmReleaseKey(namespace, name)
    is AttentionItem.GitOpsApp -> ObjectKey("Application", namespace, name, KnownVersions.ARGO)
    is AttentionItem.ArgoUnderWay -> ObjectKey("Application", namespace, name, KnownVersions.ARGO)
    is AttentionItem.Storage -> CephKey
    is AttentionItem.Certificate -> ObjectKey("Certificate", namespace, name, IntegrationPages.CERT_MANAGER)
    is AttentionItem.Database -> ObjectKey("Cluster", namespace, name, IntegrationPages.CNPG)
    is AttentionItem.OomBelowTarget -> ObjectKey(Vpas.KIND, namespace, vpa, Vpas.GROUP)
    is AttentionItem.Scrape -> ObjectKey(kind, namespace, name, group)
    is AttentionItem.Webhook -> ObjectKey(kind, null, name, Admission.GROUP)
    is AttentionItem.KubeconfigCertificate -> cluster?.let(::ClusterKey)
    is AttentionItem.AlertRules -> AlertsKey
    is AttentionItem.Unschedulable -> ObjectKey(workload.kind, workload.namespace, workload.name)
  }
