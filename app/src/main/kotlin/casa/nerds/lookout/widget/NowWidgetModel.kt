package casa.nerds.lookout.widget

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Snooze
import casa.nerds.lookout.kube.Snoozes
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** One item on the widget: its glyph, what it goes by, its kind and namespace, and the link a tap follows. */
data class WidgetItem(val severity: Severity, val name: Txt, val where: String, val link: String)

/** What a widget shows. */
sealed interface NowWidgetModel {
  /** No cluster: none is stored, or the one the widget was set to is gone. */
  data object NoCluster : NowWidgetModel

  /** [cluster] has no saved Now yet; [link] opens Now on it. */
  data class NotRead(val cluster: String, val link: String) : NowWidgetModel

  /**
   * What Now last saved for [cluster] at [savedAt]: [count] items need a person, [failing] of
   * them fail. [items] are those items worst first, and empty when [namesHidden]: then nothing
   * here names an object. [link] opens Now on the cluster.
   */
  data class Saved(
    val cluster: String,
    val savedAt: Long,
    val count: Int,
    val failing: Int,
    val items: List<WidgetItem>,
    val namesHidden: Boolean,
    val summary: NowSummary,
    val link: String,
  ) : NowWidgetModel {
    /** The [limit] worst items, for a widget that has room for that many; the headline counts them all. */
    fun rows(limit: Int): List<WidgetItem> = items.take(limit)
  }
}

object NowWidgetModels {
  /**
   * The widget of [cluster] from its saved [snapshot]: Now's list as Now shows it, [snoozes]
   * set aside. With [namesHidden] (the app lock is on) only the counts and the cluster remain.
   * [stored] are the clusters on the phone, which the links must tell [cluster] apart from.
   */
  fun of(cluster: StoredCluster?, snapshot: NowSnapshot?, snoozes: Map<String, Snooze>, namesHidden: Boolean, now: Long, stored: List<StoredCluster> = listOfNotNull(cluster)): NowWidgetModel {
    cluster ?: return NowWidgetModel.NoCluster
    val named = linkName(cluster, stored)
    val link = Links.text(LinkTarget.Now, named)
    snapshot ?: return NowWidgetModel.NotRead(cluster.context, link)
    val listed = with(snapshot) { Attention.listed(core.orEmpty(), alerts, etcd, talos, fleet, storage, databases, gitOps, flux, Helm.withoutFluxTwins(helm, flux), certificates, claims) }
    val shown =
      Snoozes.arrange(Attention.foldAlerts(listed).items, snoozes, now).entries.flatMap {
        when (it) {
          is AttentionEntry.One -> listOf(it.item)
          is AttentionEntry.Group -> it.items
        }
      }
    val items = if (namesHidden) emptyList() else shown.map { WidgetItem(it.severity, name(it), where(it), link(it, named)) }
    return NowWidgetModel.Saved(cluster.context, snapshot.savedAt, shown.size, shown.count { it.severity == Severity.FAIL }, items, namesHidden, snapshot.summary, link)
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
      is AttentionItem.FailingCronJob -> obj("CronJob", item.namespace, item.name)
      is AttentionItem.StuckDeletion -> obj("Pod", item.workload.namespace, item.pods.first())
      is AttentionItem.StuckStarting -> obj("Pod", item.workload.namespace, item.pods.first())
      is AttentionItem.NotReadyWorkload ->
        if (item.pods.size == 1) obj("Pod", item.workload.namespace, item.pods.first()) else obj(item.workload.kind, item.workload.namespace, item.workload.name)
      is AttentionItem.PendingClaim -> obj("PersistentVolumeClaim", item.namespace, item.name)
      is AttentionItem.NodeNotReady -> LinkTarget.Machine(item.node.metadata.name)
      is AttentionItem.NodePressure -> LinkTarget.Machine(item.node)
      is AttentionItem.NodeCordoned -> LinkTarget.Machine(item.node)
      is AttentionItem.TalosServices -> LinkTarget.Machine(item.machine)
      is AttentionItem.TalosTime -> LinkTarget.Machine(item.machine)
      is AttentionItem.TalosStage -> LinkTarget.Machine(item.machine)
      is AttentionItem.Alert -> item.instances.singleOrNull()?.let { LinkTarget.Alert(it.fingerprint) } ?: LinkTarget.Alerts
      is AttentionItem.AlertRules -> LinkTarget.Alerts
      is AttentionItem.Flux -> obj(item.kind, item.namespace, item.name, if (item.kind == "HelmRelease") IntegrationPages.FLUX_HELM else IntegrationPages.FLUX_KUSTOMIZE)
      is AttentionItem.HelmRelease -> obj(Helm.KIND, item.namespace, item.name, Helm.GROUP)
      is AttentionItem.GitOpsApp -> obj("Application", item.namespace, item.name, ARGO)
      is AttentionItem.Certificate -> obj("Certificate", item.namespace, item.name, IntegrationPages.CERT_MANAGER)
      is AttentionItem.Database -> obj("Cluster", item.namespace, item.name, IntegrationPages.CNPG)
      // Ceph, etcd and the Talos versions open on screens no link names.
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
      else -> raw(item.id.name)
    }

  private fun where(item: AttentionItem): String = item.id.let { listOf(it.kind, it.namespace) }.filter { it.isNotEmpty() }.joinToString(" · ")

  private const val ARGO = "argoproj.io"
}
