package casa.nerds.lookout.kube

/**
 * The versions of a custom kind its designed page was built and tested against. An operator adds
 * fields and versions over time: an object is read in a version its page knows, even when the
 * cluster prefers a newer one, and a kind served only in versions the page does not know opens on
 * the generic page.
 */
object KindVersions {

  private val V1 = listOf("v1")
  private val V1ALPHA1 = listOf("v1alpha1")
  private val V1BETA1 = listOf("v1beta1")

  private val KNOWN: Map<String, Map<String, List<String>>> =
    mapOf(
      Monitoring.PROMETHEUS to
        mapOf(
          "ServiceMonitor" to V1,
          "PodMonitor" to V1,
          "Probe" to V1,
          "Prometheus" to V1,
          "Alertmanager" to V1,
          "ThanosRuler" to V1,
          "PrometheusRule" to V1,
          "ScrapeConfig" to V1ALPHA1,
          "PrometheusAgent" to V1ALPHA1,
          "AlertmanagerConfig" to V1ALPHA1,
        ),
      Monitoring.VM to
        listOf("VMServiceScrape", "VMPodScrape", "VMNodeScrape", "VMProbe", "VMScrapeConfig", "VMAlertmanagerConfig", "VMAuth", "VMUser", "VMSingle", "VMCluster", "VMAgent", "VMAlert", "VMRule")
          .associateWith { V1BETA1 },
    )

  /** The versions known for [kind] of [group], newest first; null for a kind whose page is not held to versions. */
  fun known(group: String, kind: String): List<String>? = KNOWN[group]?.get(kind)

  /** Which version to read an object in, from the versions the cluster serves its kind in. */
  sealed interface Pick {
    /** The page is not held to versions: read in the version the cluster prefers. */
    data object Any : Pick

    /** Read in [version], which the designed page knows. */
    data class Known(val version: String) : Pick

    /** None of the versions served is known: the generic page, in the version the cluster prefers. */
    data class Unknown(val served: String) : Pick
  }

  /** The version to read [kind] of [group] in, of [served] (the cluster's preferred one first). */
  fun pick(group: String, kind: String, served: List<String>): Pick {
    val known = known(group, kind) ?: return Pick.Any
    return known.firstOrNull { it in served }?.let { Pick.Known(it) } ?: Pick.Unknown(served.firstOrNull().orEmpty())
  }
}
