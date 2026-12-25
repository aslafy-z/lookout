package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.ApiServices
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterDns
import casa.nerds.lookout.kube.ControlPlane
import casa.nerds.lookout.kube.Leases
import casa.nerds.lookout.kube.SigningRequests
import casa.nerds.lookout.kube.TalosItem

/**
 * The page an item of Now opens: what it is about. [cluster] is the key of the cluster in use,
 * whose page shows the certificate of its kubeconfig; null when there is none to open.
 */
fun AttentionItem.target(cluster: String?): NavKey? =
  when (this) {
    is AttentionItem.FailingWorkload -> ObjectKey(workload.kind, workload.namespace, workload.name)
    // One alert opens on its page; several of one name on the list, which groups them by name.
    is AttentionItem.Alert -> instances.singleOrNull()?.let { AlertKey(it.fingerprint) } ?: AlertsKey
    is AttentionItem.FailedJob -> ObjectKey("Job", namespace, name)
    is AttentionItem.FailingCronJob -> ObjectKey("CronJob", namespace, name)
    is AttentionItem.MissedRuns -> ObjectKey("CronJob", namespace, name)
    is AttentionItem.EndlessRuns -> ObjectKey("CronJob", namespace, name)
    is AttentionItem.NodeNotReady -> MachineKey(null, node.metadata.name)
    is AttentionItem.NodePressure -> MachineKey(null, node)
    is AttentionItem.NodeCordoned -> MachineKey(null, node)
    is AttentionItem.NodeClosed -> MachineKey(null, node)
    is AttentionItem.StuckDeletion -> ObjectKey("Pod", workload.namespace, pods.first())
    is AttentionItem.StuckStarting -> ObjectKey("Pod", workload.namespace, pods.first())
    is AttentionItem.NotReadyWorkload -> if (pods.size == 1) ObjectKey("Pod", workload.namespace, pods.first()) else ObjectKey(workload.kind, workload.namespace, workload.name)
    is AttentionItem.ShortWorkload -> ObjectKey(workload.kind, workload.namespace, workload.name)
    is AttentionItem.EvictedAgain -> ObjectKey(workload.kind, workload.namespace, workload.name)
    is AttentionItem.RestartsAgain -> ObjectKey(workload.kind, workload.namespace, workload.name)
    is AttentionItem.PendingClaim -> ObjectKey("PersistentVolumeClaim", namespace, name)
    is AttentionItem.LostClaim -> ObjectKey("PersistentVolumeClaim", namespace, name)
    is AttentionItem.LeavingClaim -> ObjectKey("PersistentVolumeClaim", namespace, name)
    is AttentionItem.VolumeLeft -> ObjectKey("PersistentVolume", null, name)
    is AttentionItem.VolumeFilling -> ObjectKey("PersistentVolumeClaim", namespace, name)
    is TalosItem -> target()
    is AttentionItem.OfModule -> IntegrationModules.of(integration)?.target(this) ?: opens?.let { ObjectKey(it.kind, it.namespace.ifEmpty { null }, it.name, it.group) } ?: ObjectKey(kind, namespace.ifEmpty { null }, name, group)
    is AttentionItem.Webhook -> ObjectKey(kind, null, name, Admission.GROUP)
    is AttentionItem.WaitingRequest -> ObjectKey("CertificateSigningRequest", null, request, SigningRequests.GROUP)
    is AttentionItem.StuckAutoscaler -> ObjectKey("HorizontalPodAutoscaler", namespace, name)
    is AttentionItem.NoAddress -> ObjectKey("Service", namespace, name)
    is AttentionItem.NotReadyObject -> ObjectKey(kind, namespace.ifEmpty { null }, name, group)
    is AttentionItem.StuckNamespace -> ObjectKey("Namespace", null, name)
    is AttentionItem.ApiDown -> ObjectKey(ApiServices.KIND, null, name, ApiServices.GROUP)
    is AttentionItem.NoControl -> ObjectKey(Leases.KIND, ControlPlane.NAMESPACE, part, Leases.GROUP)
    is AttentionItem.NoDns -> ObjectKey("Service", ClusterDns.NAMESPACE, ClusterDns.SERVICE)
    is AttentionItem.KubeconfigCertificate -> cluster?.let(::ClusterKey)
    is AttentionItem.ServerCertificate -> cluster?.let(::ClusterKey)
    is AttentionItem.ClocksApart -> cluster?.let(::ClusterKey)
    is AttentionItem.AlertRules -> AlertsKey
    is AttentionItem.Unschedulable -> ObjectKey(workload.kind, workload.namespace, workload.name)
  }
