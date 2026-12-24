package casa.nerds.lookout.kube

/**
 * A read of the cluster that Now makes for the trouble it tells and for nothing else. An entry
 * here is all it takes: Now follows it, the widget's background read asks for it, and the saved
 * state of Now keeps what it told until it answers again. [resource] is the kind it lists, as
 * `group/plural`: a change of one of them asks for the list again. Null when it lists none.
 */
enum class ClusterWatch(val resource: String?, val read: suspend (KubeClient) -> List<AttentionItem>) {
  /** The scheduler and the controllers of the cluster, when they no longer run. */
  CONTROL("coordination.k8s.io/leases", { ControlPlane.read(it) }),
  /** The DNS of the cluster, when nothing answers behind it. */
  DNS("discovery.k8s.io/endpointslices", { ClusterDns.read(it) }),
  /** The APIs of Services that do not answer. */
  APIS("apiregistration.k8s.io/apiservices", { ApiServices.read(it) }),
  /** The namespaces whose deletion does not end. */
  NAMESPACES("/namespaces", { StuckNamespaces.read(it) }),
  /** The volumes whose storage should have gone with their claim. */
  VOLUMES("/persistentvolumes", { VolumesLeft.read(it) }),
  /** The autoscalers that no longer scale. */
  AUTOSCALERS("autoscaling/horizontalpodautoscalers", { StuckAutoscalers.read(it) }),
  /** The Services that nothing gives the outside address they ask for. */
  ADDRESSES("/services", { LoadBalancers.read(it) }),
  /** The certificate requests that wait for an approval. */
  REQUESTS("certificates.k8s.io/certificatesigningrequests", { SigningRequests.read(it) }),
  /** The CronJobs that no longer run, or whose runs do not end. */
  RUNS("batch/cronjobs", { MissedRuns.read(it) }),
  /** The certificate of the server itself, near its end. */
  CERTIFICATE(null, { ServerCertificates.read(it) });

  companion object {
    /** The entry that lists [resource], a `group/plural`; null for a kind Now does not watch this way. */
    fun of(resource: String): ClusterWatch? = entries.firstOrNull { it.resource == resource }

    /** The items of [watches] in the order of the entries, whichever answered first. */
    fun items(watches: Map<ClusterWatch, List<AttentionItem>>): List<AttentionItem> = entries.flatMap { watches[it].orEmpty() }
  }
}
