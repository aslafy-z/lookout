package casa.nerds.lookout.widget

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.ui.now.NowRefusals
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Snooze
import casa.nerds.lookout.kube.Snoozes
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * One item on the widget: its glyph, what it goes by, its kind and namespace, the link a tap
 * follows, and [cluster], the name of its cluster when the widget reports on several.
 */
data class WidgetItem(val severity: Severity, val name: Txt, val where: String, val link: String, val cluster: String? = null)

/**
 * One cluster on the widget: what Now last saved for it at [savedAt] (null: never read), [count]
 * items that need a person, [failing] of them failing, those [items] worst first (empty when the
 * names are hidden), and the [trouble] of the last background read when it failed: the rest is
 * then its last good state. [checking]: a background read of it is under way while the widget is
 * drawn for the others. [link] opens Now on it.
 */
data class ClusterReport(
  val cluster: String,
  val link: String,
  val savedAt: Long?,
  val count: Int,
  val failing: Int,
  val items: List<WidgetItem>,
  val summary: NowSummary?,
  val trouble: FailureKind? = null,
  val checking: Boolean = false,
) {
  /** Why the cluster was not read, as Now tells it over the content it keeps: its title, and its tone, never quieter than a caution. */
  val notice: Notice?
    get() = trouble?.toNotice()?.let { n -> savedAt?.let { n.stale(Instant.ofEpochMilli(it)) } ?: n }

  /**
   * This cluster on the line of a widget that reports on several: its count, or why it was not
   * read. Being read, in Now's words: what it shows is refreshing, and one never read is checked.
   */
  val line: Txt
    get() {
      val n = notice
      return when {
        checking && savedAt != null -> txt(R.string.widget_cluster_refreshing, cluster, count)
        checking -> txt(R.string.widget_cluster_trouble, cluster, txt(R.string.now_checking))
        n != null -> txt(R.string.widget_cluster_trouble, cluster, n.title)
        savedAt == null -> txt(R.string.widget_cluster_not_read, cluster)
        else -> txt(R.string.widget_cluster_count, cluster, count)
      }
    }
}

/** What a widget shows. */
sealed interface NowWidgetModel {
  /** No cluster is stored. */
  data object NoCluster : NowWidgetModel

  /** The clusters the widget was set to were all removed from the phone, which has others. */
  data object ChosenGone : NowWidgetModel

  /**
   * The [clusters] the widget reports on, in the order it names them. With several, their
   * items are mixed worst first; with [namesHidden] (the app lock is on) nothing here names an
   * object. [link] opens Now: on the one cluster, or on the cluster in use.
   */
  data class Report(val clusters: List<ClusterReport>, val namesHidden: Boolean, val link: String) : NowWidgetModel {
    val single: ClusterReport?
      get() = clusters.singleOrNull()

    val count: Int
      get() = clusters.sumOf { it.count }

    /**
     * The headline when nothing needs a person, as Now words it for each cluster, the most
     * cautious first: a limited access, then an access not known yet ("Checking…"), then quiet.
     */
    @get:StringRes
    val quiet: Int
      get() = clusters.mapNotNull { c -> c.summary?.let(NowRefusals::quiet) }.let { q -> QUIET_ORDER.firstOrNull { it in q } ?: R.string.now_quiet }

    val failing: Int
      get() = clusters.sumOf { it.failing }

    /** Whether any cluster was ever read. */
    val read: Boolean
      get() = clusters.any { it.savedAt != null }

    /** When the least recent of the clusters read was saved: what the widget is as of. */
    val savedAt: Long?
      get() = clusters.mapNotNull { it.savedAt }.minOrNull()

    /** Worst first across the clusters: within a severity, one of each cluster in turn. */
    val items: List<WidgetItem>
      get() = NowWidgetModels.mixed(clusters.map { it.items })

    /** The [limit] worst items, for a widget that has room for that many; the headline counts them all. */
    fun rows(limit: Int): List<WidgetItem> = items.take(limit)
  }
}

object NowWidgetModels {
  /**
   * [cluster] on the widget from its saved [snapshot]: Now's list as Now shows it, [snoozes]
   * set aside. With [namesHidden] (the app lock is on) only the counts remain. [stored] are the
   * clusters on the phone, which the links must tell [cluster] apart from; [tagged] marks each
   * item with the cluster, for a widget that reports on several. [name] is what the cluster is
   * called on the widget.
   */
  fun report(
    cluster: StoredCluster,
    snapshot: NowSnapshot?,
    snoozes: Map<String, Snooze>,
    namesHidden: Boolean,
    now: Long,
    stored: List<StoredCluster> = listOf(cluster),
    trouble: FailureKind? = null,
    tagged: Boolean = false,
    name: String = cluster.context,
    checking: Boolean = false,
  ): ClusterReport {
    val named = linkName(cluster, stored)
    val link = Links.text(LinkTarget.Now, named)
    snapshot ?: return ClusterReport(name, link, null, 0, 0, emptyList(), null, trouble, checking)
    val certificate = Attention.kubeconfigCertificate(cluster.certificate, now / 1000)
    val listed = with(snapshot) { Attention.listed(core.orEmpty(), alerts, alertRules, etcd, talos, fleet, autoscaler, karpenter, storage, databases, gitOps, flux, Helm.withoutFluxTwins(helm, flux), certificates, claims, volumes, vpas, scrapes, webhooks, certificate, velero, kopiur, crossplane) }
    val folded = Attention.foldAlerts(listed)
    val shown =
      Snoozes.arrange(folded.items, snoozes, now, alertsOn = folded.alerts).entries.flatMap {
        when (it) {
          is AttentionEntry.One -> listOf(it.item)
          is AttentionEntry.Group -> it.items
        }
      }
    val tag = name.takeIf { tagged }
    val items = if (namesHidden) emptyList() else shown.map { WidgetItem(it.severity, name(it), where(it), link(it, named), tag) }
    return ClusterReport(name, link, snapshot.savedAt, shown.size, shown.count { it.severity == Severity.FAIL }, items, snapshot.summary, trouble, checking)
  }

  /** The widget of [reports], none with [chosenGone] when the ones it was set to are gone. One of several clusters opens Now on the cluster in use. */
  fun of(reports: List<ClusterReport>, namesHidden: Boolean, chosenGone: Boolean = false): NowWidgetModel =
    if (reports.isEmpty()) (if (chosenGone) NowWidgetModel.ChosenGone else NowWidgetModel.NoCluster) else NowWidgetModel.Report(reports, namesHidden, reports.singleOrNull()?.link ?: Links.text(LinkTarget.Now))

  /**
   * The items of several clusters as one list, worst first. Within a severity the clusters take
   * turns, each in Now's order, so one cluster in trouble does not push the others off a small
   * widget.
   */
  fun mixed(lists: List<List<WidgetItem>>): List<WidgetItem> =
    Severity.entries.flatMap { severity ->
      val each = lists.map { l -> l.filter { it.severity == severity } }
      (0 until (each.maxOfOrNull { it.size } ?: 0)).flatMap { i -> each.mapNotNull { it.getOrNull(i) } }
    }

  /**
   * How a link names [cluster]: its context, or its server where another stored cluster has the
   * same context (two kubeconfigs that both call theirs `default`), so a tap opens this one.
   */
  internal fun linkName(cluster: StoredCluster, stored: List<StoredCluster>): String {
    val server = cluster.server?.removePrefix("https://")?.trimEnd('/')
    val sameContext = stored.count { it.context == cluster.context } > 1
    val sameServer = stored.count { it.server?.removePrefix("https://")?.trimEnd('/') == server } > 1
    return if (sameContext && server != null && !sameServer) server else cluster.context
  }

  /** The link to the page Now opens [item] on, in [cluster]; Now itself for a page no link names. */
  fun link(item: AttentionItem, cluster: String): String = Links.text(target(item), cluster)

  private fun target(item: AttentionItem): LinkTarget =
    when (item) {
      is AttentionItem.FailingWorkload -> obj(item.workload.kind, item.workload.namespace, item.workload.name)
      is AttentionItem.Unschedulable -> obj(item.workload.kind, item.workload.namespace, item.workload.name)
      is AttentionItem.FailedJob -> obj("Job", item.namespace, item.name)
      is AttentionItem.FailingCronJob -> obj("CronJob", item.namespace, item.name)
      is AttentionItem.StuckDeletion -> obj("Pod", item.workload.namespace, item.pods.first())
      is AttentionItem.StuckStarting -> obj("Pod", item.workload.namespace, item.pods.first())
      is AttentionItem.NotReadyWorkload ->
        if (item.pods.size == 1) obj("Pod", item.workload.namespace, item.pods.first()) else obj(item.workload.kind, item.workload.namespace, item.workload.name)
      is AttentionItem.ShortWorkload -> obj(item.workload.kind, item.workload.namespace, item.workload.name)
      is AttentionItem.PendingClaim -> obj("PersistentVolumeClaim", item.namespace, item.name)
      is AttentionItem.VolumeFilling -> obj("PersistentVolumeClaim", item.namespace, item.name)
      is AttentionItem.NodeNotReady -> LinkTarget.Machine(item.node.metadata.name)
      is AttentionItem.NodePressure -> LinkTarget.Machine(item.node)
      is AttentionItem.NodeCordoned -> LinkTarget.Machine(item.node)
      is AttentionItem.TalosServices -> LinkTarget.Machine(item.machine)
      is AttentionItem.TalosTime -> LinkTarget.Machine(item.machine)
      is AttentionItem.TalosStage -> LinkTarget.Machine(item.machine)
      is AttentionItem.Alert -> item.instances.singleOrNull()?.let { LinkTarget.Alert(it.fingerprint) } ?: LinkTarget.Alerts
      is AttentionItem.AlertRules -> LinkTarget.Alerts
      is AttentionItem.Flux -> obj(item.kind, item.namespace, item.name, IntegrationPages.fluxGroup(item.kind))
      is AttentionItem.HelmRelease -> obj(Helm.KIND, item.namespace, item.name, Helm.GROUP)
      is AttentionItem.GitOpsApp -> obj("Application", item.namespace, item.name, ARGO)
      is AttentionItem.ArgoUnderWay -> obj("Application", item.namespace, item.name, ARGO)
      is AttentionItem.Certificate -> obj("Certificate", item.namespace, item.name, IntegrationPages.CERT_MANAGER)
      is AttentionItem.Database -> obj("Cluster", item.namespace, item.name, IntegrationPages.CNPG)
      is AttentionItem.Velero -> obj(item.kind, item.namespace, item.name, VeleroPages.GROUP)
      is AttentionItem.Crossplane -> LinkTarget.Object(item.kind, item.namespace.ifEmpty { null }, item.name, item.group)
      is AttentionItem.Kopiur -> LinkTarget.Object(item.kind, item.namespace.ifEmpty { null }, item.name, KopiurPages.GROUP)
      is AttentionItem.NodePool -> LinkTarget.Object("NodePool", null, item.name, Karpenter.GROUP)
      is AttentionItem.NodeClaim -> LinkTarget.Object("NodeClaim", null, item.name, Karpenter.GROUP)
      is AttentionItem.ClusterAutoscaler -> obj("ConfigMap", item.namespace, ClusterAutoscaler.STATUS)
      is AttentionItem.NodeGroupBackoff -> obj("ConfigMap", item.namespace, ClusterAutoscaler.STATUS)
      is AttentionItem.OomBelowTarget -> obj(Vpas.KIND, item.namespace, item.vpa, Vpas.GROUP)
      is AttentionItem.Scrape -> obj(item.kind, item.namespace, item.name, item.group)
      is AttentionItem.Webhook -> LinkTarget.Object(item.kind, null, item.name, Admission.GROUP)
      // Ceph, etcd and the Talos versions open on screens no link names.
      // The cluster page, where the certificate shows, has no link.
      is AttentionItem.KubeconfigCertificate,
      is AttentionItem.Storage,
      is AttentionItem.Etcd,
      is AttentionItem.TalosDrift -> LinkTarget.Now
    }

  private fun obj(kind: String, namespace: String, name: String, group: String? = null) = LinkTarget.Object(kind, namespace, name, group)

  /** What an item goes by on Now: its object's name, or the title Now gives what has none. */
  private fun name(item: AttentionItem): Txt =
    when (item) {
      is AttentionItem.Storage -> txt(R.string.now_ceph_title, item.health)
      is AttentionItem.TalosDrift -> txt(R.string.now_talos_drift_title)
      is AttentionItem.AlertRules -> txt(R.string.now_rules_title)
      is AttentionItem.KubeconfigCertificate -> txt(R.string.now_kubeconfig_certificate_title)
      else -> raw(item.id.name)
    }

  private fun where(item: AttentionItem): String = item.id.let { listOf(it.kind, it.namespace) }.filter { it.isNotEmpty() }.joinToString(" · ")

  private const val ARGO = "argoproj.io"
}

/** The headlines of an empty Now, the most cautious first. */
private val QUIET_ORDER = listOf(R.string.now_quiet_limited, R.string.now_checking)
