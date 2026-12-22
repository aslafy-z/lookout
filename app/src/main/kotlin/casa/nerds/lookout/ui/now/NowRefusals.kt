package casa.nerds.lookout.ui.now

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.MonitoringReads
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.refused
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationReads
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.Replicas
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.store.NowSummary

/**
 * Reads the credentials may not make, told apart from reads that failed: a refused list is
 * never a count of zero, an empty list or a quiet cluster.
 */
object NowRefusals {
  /** The lists Now works its items out of, besides those of the integrations. */
  private val READ = setOf(Listed.PODS, Listed.EVENTS, Listed.NODES, Listed.JOBS, Listed.CLAIMS, Listed("batch", "cronjobs")) + Replicas.PLURALS.values.map { Listed("apps", it) }

  /** Whether [value] was never read because the credentials may not read it. */
  fun refused(value: Any?, error: ReadFailure?): Boolean = Loaded(value = value, error = error).refused

  fun refused(loaded: Loaded<*>): Boolean = loaded.refused

  /**
   * A list what needs a person is worked out from: none when the credentials may not read it,
   * so the other lists are still looked at; null while unknown. Its tile says the refusal.
   */
  fun <T> listed(loaded: Loaded<List<T>>): List<T>? = loaded.value ?: emptyList<T>().takeIf { loaded.refused }

  /** Why the nodes or pods could not be read: a list the credentials may not read is not a failure of the read. */
  fun problem(nodes: Loaded<*>, pods: Loaded<*>): ReadFailure? = nodes.error?.takeUnless { nodes.refused } ?: pods.error?.takeUnless { pods.refused }

  /** When the list that failed ([problem]) was last read; null when it never was. */
  fun problemSince(nodes: Loaded<*>, pods: Loaded<*>): Long? =
    (if (nodes.error != null && !nodes.refused) nodes else pods).fetchedAt.takeIf { it > 0 }

  /** Whether the credentials may not read all of what Now reads: the nodes, or every namespace of a list Now reads. */
  fun limited(access: AccessView): Boolean = !access.everyNamespace || !access.nodes || access.refused.any { it in READ }

  /** The lists of the monitoring operators' scrapes Now reads, whichever operator is found: the scrapes, their scrapers and the Services they pick. */
  private val SCRAPES =
    (Monitoring.SCRAPE_KINDS.flatMap { (group, kinds) -> kinds.map { group to it } } + listOf(Monitoring.PROMETHEUS to "Prometheus", Monitoring.PROMETHEUS to "PrometheusAgent", Monitoring.VM to "VMAgent"))
      .mapNotNull { (group, kind) -> MonitoringReads.PLURALS[kind]?.let { Listed(group, it) } }
      .toSet() + Listed.SERVICES

  /** The lists Now reads of [kind], each through the access of the connection; none for an integration read otherwise (through a service, one object). */
  fun lists(kind: IntegrationKind): Set<Listed> =
    when (kind) {
      IntegrationKind.ARGO_CD -> setOf(Listed(KnownVersions.ARGO, "applications"))
      IntegrationKind.ROOK_CEPH -> setOf(Listed(KnownVersions.CEPH, "cephclusters"))
      IntegrationKind.CERT_MANAGER -> setOf(Listed(IntegrationPages.CERT_MANAGER, "certificates"))
      IntegrationKind.CLOUDNATIVE_PG -> setOf(Listed(IntegrationPages.CNPG, "clusters"))
      // Its pods come from the shared pod list, which Now reads anyway.
      IntegrationKind.VERTICAL_POD_AUTOSCALER -> setOf(Listed(Vpas.GROUP, Vpas.PLURAL))
      IntegrationKind.FLUX -> setOf(Listed(IntegrationPages.FLUX_KUSTOMIZE, "kustomizations"), Listed(IntegrationPages.FLUX_HELM, "helmreleases")) + IntegrationReads.FLUX_SOURCES.map { Listed(IntegrationPages.FLUX_SOURCE, it.second) }
      IntegrationKind.VELERO -> IntegrationReads.VELERO.map { Listed(VeleroPages.GROUP, it.second) }.toSet()
      IntegrationKind.KOPIUR -> IntegrationReads.KOPIUR.map { Listed(KopiurPages.GROUP, it.second) }.toSet() + IntegrationReads.KOPIUR_SHARED
      // The composites are of the cluster's own kinds: the definitions stand for them.
      IntegrationKind.CROSSPLANE -> IntegrationReads.CROSSPLANE.toSet()
      IntegrationKind.PROMETHEUS_OPERATOR, IntegrationKind.VM_OPERATOR -> SCRAPES
      IntegrationKind.HELM -> setOf(Listed("", "secrets"), Listed("", "configmaps"))
      else -> emptySet()
    }

  /**
   * Whether a list of an integration in [inUse] was refused across the cluster: the read kept
   * what it could (Schedules without Backups, say), so what it found is not all there is.
   */
  fun partly(access: AccessView, inUse: Set<IntegrationKind>): Boolean = inUse.any { kind -> lists(kind).any { it in access.refused } }

  /** The headline when nothing needs a person: quiet only when every list was read whole, checking while that is not known. */
  @StringRes
  fun quiet(summary: NowSummary): Int =
    when {
      summary.quietKnown -> R.string.now_quiet
      summary.limited == null && summary.refused.isEmpty() -> R.string.now_checking
      else -> R.string.now_quiet_limited
    }
}
