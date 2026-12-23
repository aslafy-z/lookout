package casa.nerds.lookout.navigation

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.IntegrationReads
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.NowList
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.ui.now.NowPart

/** What a pin of Now says of what it names. */
enum class PinState {
  FAIL,
  LOOK,

  /** Now lists nothing about it. */
  CALM,

  /** Now does not watch such an object, or has read nothing yet: the pin says nothing. */
  UNKNOWN;

  companion object {
    /** The built-in kinds whose trouble Now lists. */
    private val KINDS = setOf("Namespace", "Node", "Pod", "Deployment", "StatefulSet", "DaemonSet", "CronJob", "PersistentVolumeClaim", "MutatingWebhookConfiguration", "ValidatingWebhookConfiguration")

    /** The other kinds whose trouble Now lists, by group, each with the part of Now that reads them. */
    private val READ: Map<String, Pair<Set<String>, NowPart>> =
      mapOf(
        KnownVersions.ARGO to (setOf("Application") to NowPart.GIT_OPS),
        KnownVersions.CEPH to (setOf("CephCluster") to NowPart.STORAGE),
        IntegrationPages.CERT_MANAGER to (setOf("Certificate") to NowPart.CERTIFICATES),
        IntegrationPages.CNPG to (setOf("Cluster") to NowPart.DATABASES),
        IntegrationPages.FLUX_KUSTOMIZE to (setOf("Kustomization") to NowPart.FLUX),
        IntegrationPages.FLUX_HELM to (setOf("HelmRelease") to NowPart.FLUX),
        IntegrationPages.FLUX_SOURCE to (IntegrationReads.FLUX_SOURCES.map { it.first }.toSet() to NowPart.FLUX),
        Karpenter.GROUP to (setOf("NodePool", "NodeClaim") to NowPart.KARPENTER),
        VeleroPages.GROUP to (setOf("Schedule", "Backup", "BackupStorageLocation", "Restore") to NowPart.VELERO),
        KopiurPages.GROUP to (setOf("SnapshotSchedule", "Snapshot", "Repository", "ClusterRepository", "Restore", "Maintenance") to NowPart.KOPIUR),
      ) +
        Monitoring.SCRAPE_KINDS.mapValues { (_, kinds) -> kinds.toSet() to NowPart.SCRAPES } +
        IntegrationModules.all.flatMap { m -> m.watched.map { (group, kinds) -> group to (kinds to NowPart.of(m)) } }

    /**
     * The state of [pin] from what Now lists ([list], null until it is known): the worst item about
     * it, a namespace having those of all it holds. A snoozed item is told by no pin, as it is by
     * no headline; what is under way and as expected leaves a pin calm. A machine has [hosts], its
     * name and its address: an alert on what its node exporter measures names it only by them.
     * [look] says its row in Machines asks for one, which Now does not list.
     * [read] are the parts of Now a read of this run told: an object of another is not known to be fine.
     */
    fun of(pin: ObjectKey, list: NowList?, hosts: Set<String> = emptySet(), look: Boolean = false, read: Set<NowPart>): PinState {
      if (list == null) return UNKNOWN
      val items = list.entries.flatMap { if (it is AttentionEntry.Group) it.items else listOf((it as AttentionEntry.One).item) }
      return when (items.filter { it.about(pin, hosts) }.minOfOrNull { it.severity }) {
        Severity.FAIL -> FAIL
        Severity.WARN -> LOOK
        Severity.UNDER_WAY -> if (look) LOOK else CALM
        null -> if (look) LOOK else if (pin.watched(read)) CALM else UNKNOWN
      }
    }

    private fun ObjectKey.watched(read: Set<NowPart>): Boolean = builtIn in KINDS || READ[group]?.let { (kinds, part) -> kind in kinds && part in read } == true

    /** Whether the item names what is pinned: the object itself, a pod or a machine it lists, an object an alert is about, or any of these in a pinned namespace. */
    private fun AttentionItem.about(pin: ObjectKey, hosts: Set<String>): Boolean {
      if (pin.builtIn == "Node" && this is AttentionItem.Alert && instances.any { it.machine in hosts }) return true
      val subjects = named()
      if (pin.builtIn == "Namespace") return subjects.any { it.namespace == pin.name }
      if (subjects.none { it.kind == pin.kind && it.name == pin.name && it.namespace == pin.namespace.orEmpty() }) return false
      // Two groups may have a kind of one name: a Cluster of CloudNativePG is none of Cluster API.
      val group = (target(null) as? ObjectKey)?.takeIf { it.kind == pin.kind }?.group ?: return true
      return pin.group.isNullOrEmpty() || pin.group == group
    }

    /** What the item is about, as [Attention] names it, and what its page opens on. A scrape is about itself, not what it scrapes. */
    private fun AttentionItem.named(): List<Subject> {
      val own = id.let { Subject(it.kind, it.namespace, it.name) }
      return when (this) {
        is AttentionItem.Scrape -> listOf(own)
        // An alert on a machine names the pod that measured it, which is fine.
        is AttentionItem.Alert -> instances.filter { it.machine == null }.mapNotNull { it.target }
        else -> with(Attention) { subjects } + own
      }
    }
  }
}
