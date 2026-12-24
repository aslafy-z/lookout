package casa.nerds.lookout.kube

/**
 * A list of the cluster that Now reads for the trouble it tells and for nothing else. An entry
 * here is all it takes: Now follows it, the widget's background read asks for it, and the saved
 * state of Now keeps what it told until it answers again.
 */
enum class ClusterWatch(val read: suspend (KubeClient) -> List<AttentionItem>) {
  /** The APIs of Services that do not answer. */
  APIS({ ApiServices.read(it) }),
  /** The namespaces whose deletion does not end. */
  NAMESPACES({ StuckNamespaces.read(it) }),
  /** The autoscalers that no longer scale. */
  AUTOSCALERS({ StuckAutoscalers.read(it) }),
  /** The certificate requests that wait for an approval. */
  REQUESTS({ SigningRequests.read(it) }),
  /** The CronJobs that no longer run. */
  RUNS({ MissedRuns.read(it) });

  companion object {
    /** The items of [watches] in the order of the entries, whichever answered first. */
    fun items(watches: Map<ClusterWatch, List<AttentionItem>>): List<AttentionItem> = entries.flatMap { watches[it].orEmpty() }
  }
}
