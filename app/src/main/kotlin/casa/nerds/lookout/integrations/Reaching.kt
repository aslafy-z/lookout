package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.VolumeSnapshots
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * A kind whose objects may take more with them than the cluster deletes itself: what they deployed,
 * a machine, data kept elsewhere. [plural] is how they are listed in a namespace; null for a kind
 * that is in none, or holds nothing outside of its own. [count] says how many of some objects do:
 * for the delete of their namespace by what is outside of it, for that of their kind (null) by all.
 * One that is [first] is listed before the others when there are too many to list them all.
 */
class Reaching(val group: String, val kind: String, val plural: String?, val first: Boolean = false, val count: suspend (kube: KubeClient, objects: List<JsonObject>, namespace: String?) -> Int) {
  companion object {
    /** A kind whose objects tell it themselves: the ones that [takes] picks. */
    fun each(group: String, kind: String, plural: String?, first: Boolean = false, takes: (obj: JsonObject, namespace: String?) -> Boolean): Reaching =
      Reaching(group, kind, plural, first) { _, objects, namespace -> objects.count { takes(it, namespace) } }

    /** Whether a delete of [namespace] does not take [ref] by itself; a null one takes nothing. */
    fun outside(ref: Ref, namespace: String?): Boolean = namespace == null || (ref.namespace != namespace && !(ref.kind == "Namespace" && ref.name == namespace))
  }
}

/** What the sheet of a Namespace's delete, or of a CustomResourceDefinition's, says of the objects that go and take more with them. */
object Reaches {
  private val kinds: List<Reaching> =
    IntegrationModules.all.flatMap { it.reaching } + Reaching(VolumeSnapshots.GROUP, "VolumeSnapshot", "volumesnapshots") { kube, snapshots, _ -> VolumeSnapshots.losing(kube, snapshots) }

  /** For the delete of a namespace while the kinds the cluster serves are not known. */
  val notRead: ModuleDelete
    get() = ModuleDelete(unread = listOf(kinds.filter { it.plural != null }.joinToString { it.kind }))

  /** How many of the cluster's own kinds are listed at most, a request each: the provider of a cloud may bring hundreds. */
  const val OWN_KINDS = 40

  /** How many of those kinds are named at most. */
  private const val NAMED = 6

  /**
   * For the delete of [namespace]: null when nothing in it does. A kind that cannot be read is
   * told as such, those of the cluster's own [served] ones on one row with those past [OWN_KINDS].
   */
  suspend fun ofNamespace(kube: KubeClient, versionOf: VersionOf, served: ApiCatalog, namespace: String): ModuleDelete? = coroutineScope {
    val known = kinds.filter { it.plural != null && versionOf(it.group, it.kind) != null }.map { it to async { counted(kube, versionOf, it, namespace) } }
    val own = served.kinds.filter { it.type.namespaced }.mapNotNull { kind -> IntegrationModules.reachingOf(kind)?.let { it to kind.type.version } }.sortedByDescending { it.first.first }
    val listed = own.take(OWN_KINDS).map { (kind, version) -> kind to async { counted(kube, { _, _ -> version }, kind, namespace) } }
    val unread = known.filter { it.second.await() == null }.map { it.first.kind }
    val ownUnread = listed.filter { it.second.await() == null }.map { it.first.kind } + own.drop(OWN_KINDS).map { it.first.kind }
    val taking = (known + listed).mapNotNull { (kind, count) -> count.await()?.takeIf { it > 0 }?.let { "${kind.kind} ($it)" } }
    if (unread.isEmpty() && ownUnread.isEmpty() && taking.isEmpty()) return@coroutineScope null
    ModuleDelete(
      unread = unread + listOfNotNull(ownUnread.takeIf { it.isNotEmpty() }?.let(::named)),
      warning = if (taking.isEmpty()) null else txt(R.string.delete_reach_namespace, named(taking)),
    )
  }

  /** The first [NAMED] of [names], and how many more there are. */
  private fun named(names: List<String>): String = names.take(NAMED).joinToString() + if (names.size > NAMED) " +${names.size - NAMED}" else ""

  /**
   * For the delete of [kind] of [group], which deletes each of its [objects] first: null when
   * none does. All of them may when what they hold cannot be read. When these are but the
   * [first] ones, it says so of all that is counted on them.
   */
  suspend fun ofKind(kube: KubeClient, group: String, kind: String, objects: List<JsonObject>, first: Boolean = false): ModuleDelete? {
    val known = kinds.firstOrNull { it.group == group && it.kind == kind }
    val count =
      when {
        objects.isEmpty() -> 0
        known == null -> objects.count { IntegrationModules.deletes(it)?.warning != null }
        else ->
          try {
            known.count(kube, objects, null)
          } catch (_: IOException) {
            objects.size
          }
      }
    val warning =
      when {
        count == 0 -> null
        first -> plural(R.plurals.delete_reach_kind_first, count, count, objects.size)
        else -> plural(R.plurals.delete_reach_kind, count, count)
      }
    val note = if (first) txt(R.string.delete_reach_first, objects.size) else null
    return if (warning == null && note == null) null else ModuleDelete(warning = warning, note = note)
  }

  /** How many objects of [kind] in [namespace] take something outside of it; null when that cannot be read. */
  private suspend fun counted(kube: KubeClient, versionOf: VersionOf, kind: Reaching, namespace: String): Int? {
    val objects = IntegrationReads.within(kube, versionOf, kind.group, kind.kind, kind.plural.orEmpty(), namespace) ?: return null
    return try {
      if (objects.isEmpty()) 0 else kind.count(kube, objects, namespace)
    } catch (_: IOException) {
      null
    }
  }
}
