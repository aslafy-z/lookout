package casa.nerds.lookout.widget

import casa.nerds.lookout.integrations.IntegrationModules
import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.kube.TalosItems
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.ui.now.NowRefusals
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.ItemId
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
import java.time.Instant

/**
 * One item on the widget: its glyph, what it goes by, its kind and namespace, the link a tap
 * follows, and [cluster], the name of its cluster when the widget reports on several. [seenAt]
 * is when the app read it, for what no background read asks and the app has not read of late.
 */
data class WidgetItem(val severity: Severity, val name: Txt, val where: String, val link: String, val cluster: String? = null, val seenAt: Long? = null)

/**
 * One cluster on the widget: what Now last saved for it at [savedAt] (null: never read), [count]
 * items that need a person, [failing] of them failing, those [items] worst first (empty when the
 * names are hidden), and the [trouble] of the last background read when it failed: the rest is
 * then its last good state. [checking]: a background read of it is under way while the widget is
 * drawn for the others. [old]: its reads were missed since ([RefreshSchedule.old]). [link] opens
 * Now on it.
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
  val old: Boolean = false,
) {
  /** Why the cluster was not read, as Now tells it over the content it keeps: its title, and its tone, never quieter than a caution. */
  val notice: Notice?
    get() = trouble?.toNotice()?.let { n -> savedAt?.let { n.stale(Instant.ofEpochMilli(it)) } ?: n }

  /** The tone of the stale glyph for content kept from before a read that failed or was missed; null while it is read again, or when nothing is kept. */
  val stale: Tone?
    get() = if (checking || savedAt == null) null else notice?.tone ?: Tone.CAUTION.takeIf { old }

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
   * object. [link] opens Now: on the one cluster, or on the cluster in use. With [readsOff]
   * only the app reads.
   */
  data class Report(val clusters: List<ClusterReport>, val namesHidden: Boolean, val link: String, val readsOff: Boolean = false) : NowWidgetModel {
    val single: ClusterReport?
      get() = clusters.singleOrNull()

    val count: Int
      get() = clusters.sumOf { it.count }

    /**
     * The headline when nothing needs a person, as Now words it for each cluster, the most
     * cautious first: a limited access, then an access not known yet or a first read under way
     * ("Checking…"), then quiet. One of several that was not read, or not of late, may hide
     * trouble: the line under the headline says which, and why. A lone one says it beside its age.
     */
    @get:StringRes
    val quiet: Int
      get() {
        if (single == null && clusters.any { !it.checking && (it.savedAt == null || it.trouble != null || it.old) }) return R.string.widget_not_all_read
        val told = clusters.map { c -> c.summary?.let(NowRefusals::quiet) ?: R.string.now_checking }
        return QUIET_ORDER.firstOrNull { it in told } ?: R.string.now_quiet
      }

    val failing: Int
      get() = clusters.sumOf { it.failing }

    /** Whether any cluster was ever read. */
    val read: Boolean
      get() = clusters.any { it.savedAt != null }

    /** When the least recent of the clusters read was saved: what the widget is as of. */
    val savedAt: Long?
      get() = clusters.mapNotNull { it.savedAt }.minOrNull()

    /** The tone of the stale glyph beside the age: the worst of the clusters'. */
    val stale: Tone?
      get() = clusters.mapNotNull { it.stale }.maxOrNull()

    /** What is told beside the age: why a lone cluster was not read, or that no read ran since. */
    val staleWhy: Txt?
      get() {
        val waiting = clusters.filterNot { it.checking }
        return single?.let { waiting.singleOrNull()?.notice?.title } ?: txt(R.string.widget_missed).takeIf { waiting.any { it.old && it.trouble == null } }
      }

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
   * called on the widget. [reboots] are its machines on their way back from a reboot asked here, as
   * [TalosItems.rebooting] takes them: they need nobody.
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
    old: Boolean = false,
    reboots: Map<String, Long> = emptyMap(),
  ): ClusterReport {
    val at = serverToTell(cluster, stored)
    val link = Links.text(LinkTarget.Now, cluster.context, at)
    snapshot ?: return ClusterReport(name, link, null, 0, 0, emptyList(), null, trouble, checking)
    val certificate = Attention.kubeconfigCertificate(cluster.ends, now / 1000)
    val listed = with(snapshot) { Attention.listed(core.orEmpty(), alerts, alertRules, etcd, talos, fleet, claims, volumes, webhooks, ClusterWatch.items(watches), certificate, IntegrationModules.items(modules)) }
    val folded = Attention.foldAlerts(TalosItems.rebooting(listed, reboots))
    val shown =
      Snoozes.arrange(folded.items, snoozes, now, alertsOn = folded.alerts).entries.flatMap {
        when (it) {
          is AttentionEntry.One -> listOf(it.item)
          is AttentionEntry.Group -> it.items
        }
      }
    val tag = name.takeIf { tagged }
    val seenAt = snapshot.appReadAt?.takeIf { now - it > RefreshSchedule.OLD_AFTER }
    val seen = if (seenAt == null) emptySet() else seenBefore(snapshot)
    val items = if (namesHidden) emptyList() else shown.map { WidgetItem(it.severity, name(it), where(it), link(it, cluster.context, at), tag, seenAt.takeIf { _ -> it.id in seen }) }
    return ClusterReport(name, link, snapshot.savedAt, shown.size, shown.count { it.severity == Severity.FAIL }, items, snapshot.summary, trouble, checking, old)
  }

  /** The items of [snapshot] that no background read asks for ([NowSnapshot.appReadAt]) nor tells of by itself. */
  private fun seenBefore(snapshot: NowSnapshot): Set<ItemId> =
    with(snapshot) { listOf(talos, fleet, etcd, volumes, alertRules).flatten().mapTo(HashSet()) { it.id } - core.orEmpty().mapTo(HashSet()) { it.id } }

  /** The widget of [reports], none with [chosenGone] when the ones it was set to are gone; with [readsOff] only the app reads. One of several clusters opens Now on the cluster in use. */
  fun of(reports: List<ClusterReport>, namesHidden: Boolean, chosenGone: Boolean = false, readsOff: Boolean = false): NowWidgetModel =
    if (reports.isEmpty()) (if (chosenGone) NowWidgetModel.ChosenGone else NowWidgetModel.NoCluster) else NowWidgetModel.Report(reports, namesHidden, reports.singleOrNull()?.link ?: Links.text(LinkTarget.Now), readsOff)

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
   * The server a link names beside the context of [cluster] where another stored cluster has the
   * same context (two kubeconfigs that both call theirs `default`), so a tap opens this one.
   */
  fun serverToTell(cluster: StoredCluster, stored: List<StoredCluster>): String? =
    cluster.server?.removePrefix("https://")?.trimEnd('/')?.takeIf { stored.count { it.context == cluster.context } > 1 }

  /** The link to the page Now opens [item] on, in [cluster] at [server] when that name is not enough; Now itself for a page no link names. */
  fun link(item: AttentionItem, cluster: String, server: String? = null): String = Links.text(target(item), cluster, server)

  /** Etcd, the Talos versions, the screens of modules and the page of a cluster have no link. */
  private fun target(item: AttentionItem): LinkTarget =
    when (val page = item.target(null)) {
      is ObjectKey -> LinkTarget.Object(page.kind, page.namespace, page.name, page.group)
      is MachineKey -> LinkTarget.Machine(page.name)
      is AlertKey -> LinkTarget.Alert(page.fingerprint)
      AlertsKey -> LinkTarget.Alerts
      else -> LinkTarget.Now
    }

  /** What an item goes by on Now: its object's name, or the title Now gives what has none. */
  private fun name(item: AttentionItem): Txt =
    when (item) {
      is AttentionItem.OfModule -> item.title ?: raw(item.name)
      is TalosItem -> item.title ?: raw(item.id.name)
      is AttentionItem.AlertRules -> item.title
      is AttentionItem.KubeconfigCertificate -> txt(if (item.token) R.string.now_kubeconfig_token_title else R.string.now_kubeconfig_certificate_title)
      is AttentionItem.ServerCertificate -> txt(R.string.now_server_certificate_title)
      is AttentionItem.ClocksApart -> txt(R.string.now_clock_title)
      else -> raw(item.id.name)
    }

  private fun where(item: AttentionItem): String = item.id.let { listOf(it.kind, it.namespace) }.filter { it.isNotEmpty() }.joinToString(" · ")
}

/** The headlines of an empty Now, the most cautious first. */
private val QUIET_ORDER = listOf(R.string.now_quiet_limited, R.string.now_checking)
