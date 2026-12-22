package casa.nerds.lookout.navigation

import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.CrossplanePages
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.NowList
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.id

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

    /** The groups whose objects Now lists when they need a person. */
    private val GROUPS =
      setOf(KnownVersions.ARGO, KnownVersions.CEPH, IntegrationPages.CERT_MANAGER, IntegrationPages.CNPG, IntegrationPages.FLUX_KUSTOMIZE, IntegrationPages.FLUX_HELM, IntegrationPages.FLUX_SOURCE, Karpenter.GROUP, VeleroPages.GROUP, KopiurPages.GROUP, CrossplanePages.PACKAGES)

    /**
     * The state of [pin] from what Now lists ([list], null until it is known): the worst item about
     * it, a namespace having those of all it holds. A snoozed item is told by no pin, as it is by
     * no headline; what is under way and as expected leaves a pin calm. A machine has [hosts], its
     * name and its address: an alert on what its node exporter measures names it only by them.
     */
    fun of(pin: ObjectKey, list: NowList?, hosts: Set<String> = emptySet()): PinState {
      if (list == null) return UNKNOWN
      val items = list.entries.flatMap { if (it is AttentionEntry.Group) it.items else listOf((it as AttentionEntry.One).item) }
      return when (items.filter { it.about(pin, hosts) }.minOfOrNull { it.severity }) {
        Severity.FAIL -> FAIL
        Severity.WARN -> LOOK
        Severity.UNDER_WAY -> CALM
        null -> if (pin.watched) CALM else UNKNOWN
      }
    }

    private val ObjectKey.watched: Boolean
      get() = builtIn in KINDS || group in GROUPS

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
        is AttentionItem.TalosServices -> listOf(Subject("Node", "", node ?: machine))
        is AttentionItem.TalosTime -> listOf(Subject("Node", "", node ?: machine))
        is AttentionItem.TalosStage -> listOf(Subject("Node", "", node ?: machine))
        else -> with(Attention) { subjects } + own
      }
    }
  }
}
