package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ReadPace

/**
 * A read of the cluster that Now makes for the trouble it tells and for nothing else. An entry
 * here is all it takes: Now follows it, the widget's background read asks for it, and the saved
 * state of Now keeps what it told until it answers again. [resource] is the kind it lists, as
 * `group/plural`: a change of one of them asks for the list again. Null when it lists none, or
 * several. [read] is made every [pace].
 */
enum class ClusterWatch(val resource: String?, val read: suspend (KubeClient, Beside) -> List<AttentionItem>, val pace: ReadPace = ReadPace.WORKLOADS) {
  /** The scheduler and the controllers of the cluster, when they no longer run. */
  CONTROL("coordination.k8s.io/leases", { kube, _ -> ControlPlane.read(kube) }),
  /** The DNS of the cluster, when nothing answers behind it. */
  DNS("discovery.k8s.io/endpointslices", { kube, _ -> ClusterDns.read(kube) }),
  /** The APIs of Services that do not answer. */
  APIS("apiregistration.k8s.io/apiservices", { kube, _ -> ApiServices.read(kube) }),
  /** The namespaces whose deletion does not end. */
  NAMESPACES("/namespaces", { kube, _ -> StuckNamespaces.read(kube) }),
  /** The volumes whose storage should have gone with their claim. */
  VOLUMES("/persistentvolumes", { kube, _ -> VolumesLeft.read(kube) }),
  /** The autoscalers that no longer scale. */
  AUTOSCALERS("autoscaling/horizontalpodautoscalers", { kube, _ -> StuckAutoscalers.read(kube) }),
  /** The Services that nothing gives the outside address they ask for. */
  ADDRESSES("/services", { kube, _ -> LoadBalancers.read(kube) }),
  /** The certificate requests that wait for an approval. */
  REQUESTS("certificates.k8s.io/certificatesigningrequests", { kube, _ -> SigningRequests.read(kube) }),
  /** The CronJobs that no longer run, or whose runs do not end. */
  RUNS("batch/cronjobs", { kube, _ -> MissedRuns.read(kube) }),
  /** The certificate of the server itself, near its end. */
  CERTIFICATE(null, { kube, _ -> ServerCertificates.read(kube) }),
  /** The clock of the server, when it is not that of this device. */
  CLOCK(null, { kube, _ -> ClusterClock.read(kube) }, ReadPace.SLOW),
  /** The objects of kinds no module tells of that say themselves they are not ready. */
  OTHER_KINDS(null, { kube, beside -> OtherKinds.read(kube, beside.kinds(), beside.before) }, ReadPace.SLOW);

  /** What a read may need beside its list: what it told [before], and the [kinds] the cluster serves. */
  class Beside(val before: List<AttentionItem>, val kinds: suspend () -> ApiCatalog)

  companion object {
    /** The entry that lists [resource], a `group/plural`; null for a kind Now does not watch this way. */
    fun of(resource: String): ClusterWatch? = entries.firstOrNull { it.resource == resource } ?: OTHER_KINDS.takeIf { OtherKinds.concerns(resource) }

    /** The items of [watches] in the order of the entries, whichever answered first. */
    fun items(watches: Map<ClusterWatch, List<AttentionItem>>): List<AttentionItem> = entries.flatMap { watches[it].orEmpty() }
  }
}
