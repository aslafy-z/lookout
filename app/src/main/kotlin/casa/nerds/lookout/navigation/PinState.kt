package casa.nerds.lookout.navigation

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionEntry
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.NowList
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.ui.now.NowPart

/** What a pin of Now says of what it names. */
enum class PinState {
  FAIL,
  LOOK,

  /** It is no longer in the cluster. */
  GONE,

  /** Now lists nothing about it. */
  CALM,

  /** Now does not watch such an object, has read nothing yet, or may not read it: the pin says nothing. */
  UNKNOWN;

  companion object {
    /** The built-in kinds whose trouble Now lists. */
    private val KINDS = setOf("Namespace", "Node", "Pod", "Deployment", "StatefulSet", "DaemonSet", "CronJob", "PersistentVolumeClaim", "MutatingWebhookConfiguration", "ValidatingWebhookConfiguration")

    /** The other kinds whose trouble Now lists, by group, each with the part of Now that reads them: two integrations may share a group. */
    private val READ: Map<String, List<Pair<Set<String>, NowPart>>> =
      IntegrationModules.all.flatMap { m -> m.watched.map { (group, kinds) -> group to (kinds to NowPart.OfModule(m.kind)) } }.groupBy({ it.first }, { it.second })

    /**
     * The state of [pin] from what Now lists ([list], null until it is known): the worst item about
     * it, a namespace having those of all it holds. A snoozed item is told by no pin, as it is by
     * no headline; what is under way and as expected leaves a pin calm. A machine has [hosts], its
     * name and its address: an alert on what its node exporter measures names it only by them.
     * [look] says its row in Machines asks for one, which Now does not list.
     * [read] are the parts of Now a read of this run told: an object of another is not known to be fine.
     * [gone] says the cluster no longer has it, told unless Now still lists something about it.
     * [access] is what the credentials may list: an object of a refused list is not known to be fine either.
     */
    fun of(pin: ObjectKey, list: NowList?, hosts: Set<String> = emptySet(), look: Boolean = false, read: Set<NowPart>, gone: Boolean = false, access: AccessView? = null): PinState {
      if (list == null) return if (gone) GONE else UNKNOWN
      val items = list.entries.flatMap { if (it is AttentionEntry.Group) it.items else listOf((it as AttentionEntry.One).item) }
      return when (items.filter { it.about(pin, hosts) }.minOfOrNull { it.severity }) {
        Severity.FAIL -> FAIL
        Severity.WARN -> LOOK
        Severity.UNDER_WAY -> if (look) LOOK else if (gone) GONE else CALM
        null -> if (look) LOOK else if (gone) GONE else if (pin.watched(read) && (access == null || !pin.refused(access))) CALM else UNKNOWN
      }
    }

    private fun ObjectKey.watched(read: Set<NowPart>): Boolean = builtIn in KINDS || READ[group].orEmpty().any { (kinds, part) -> kind in kinds && part in read }

    /** Whether [access] does not give the list this object is in, for its namespace; the trouble of a namespace is that of its pods. */
    private fun ObjectKey.refused(access: AccessView): Boolean {
      val of = if (builtIn == "Namespace") name else namespace
      val list = if (builtIn == "Namespace") Listed.PODS else ResourceTypes.forKind(builtIn.orEmpty())?.let(::Listed) ?: moduleList()
      return list != null && list in access.refused && (of == null || of !in access.namespaces || access.missing(list))
    }

    /** The list the module that watches this object reads it in, by its plural. */
    private fun ObjectKey.moduleList(): Listed? {
      val one = kind.lowercase()
      val plurals = setOf(one + "s", one + "es", one.dropLast(1) + "ies")
      return IntegrationModules.watching(group, kind)?.lists?.firstOrNull { it.group == group && it.resource in plurals }
    }

    /** Whether the item names what is pinned: the object itself, a pod or a machine it lists, an object an alert is about, or any of these in a pinned namespace. */
    private fun AttentionItem.about(pin: ObjectKey, hosts: Set<String>): Boolean {
      if (pin.builtIn == "Node" && this is AttentionItem.Alert && instances.any { it.machine in hosts }) return true
      val subjects = named()
      if (pin.builtIn == "Namespace") return subjects.any { it.namespace == pin.name }
      if (subjects.none { it.kind == pin.kind && it.name == pin.name && it.namespace == pin.namespace.orEmpty() }) return false
      // Two groups may have a kind of one name: a Cluster may be a database, or one of Cluster API.
      val group = (target(null) as? ObjectKey)?.takeIf { it.kind == pin.kind }?.group ?: return true
      return pin.group.isNullOrEmpty() || pin.group == group
    }

    /** What the item is about, as [Attention] names it, and what its page opens on. An item of a module is about its own object, and those it stands for, not the others in its trouble. */
    private fun AttentionItem.named(): List<Subject> {
      val own = id.let { Subject(it.kind, it.namespace, it.name) }
      return when (this) {
        is AttentionItem.OfModule -> standsFor + own
        // An alert on a machine names the pod that measured it, which is fine.
        is AttentionItem.Alert -> instances.filter { it.machine == null }.mapNotNull { it.target }
        else -> with(Attention) { subjects } + own
      }
    }
  }
}
