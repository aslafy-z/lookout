package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.VolumeSnapshots
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * A kind whose objects may take more with them than the cluster deletes itself: what they deployed,
 * a machine, data kept elsewhere. [plural] is how they are listed in a namespace; null for a kind
 * that is in none, or holds nothing outside of its own. [count] says how many of some objects do:
 * for the delete of their namespace by what is outside of it, for that of their kind (null) by all.
 */
class Reaching(val group: String, val kind: String, val plural: String?, val count: suspend (kube: KubeClient, objects: List<JsonObject>, namespace: String?) -> Int) {
  companion object {
    /** A kind whose objects tell it themselves: the ones that [takes] picks. */
    fun each(group: String, kind: String, plural: String?, takes: (obj: JsonObject, namespace: String?) -> Boolean): Reaching =
      Reaching(group, kind, plural) { _, objects, namespace -> objects.count { takes(it, namespace) } }

    /** Whether a delete of [namespace] does not take [ref] by itself; a null one takes nothing. */
    fun outside(ref: Ref, namespace: String?): Boolean = namespace == null || (ref.namespace != namespace && !(ref.kind == "Namespace" && ref.name == namespace))
  }
}

/** What the sheet of a Namespace's delete, or of a CustomResourceDefinition's, says of the objects that go and take more with them. */
object Reaches {
  private val kinds: List<Reaching> =
    IntegrationModules.all.flatMap { it.reaching } + Reaching(VolumeSnapshots.GROUP, "VolumeSnapshot", "volumesnapshots") { kube, snapshots, _ -> VolumeSnapshots.losing(kube, snapshots) }

  /** For the delete of [namespace]: null when nothing in it does. A kind that cannot be read is told as such. */
  suspend fun ofNamespace(kube: KubeClient, versionOf: VersionOf, namespace: String): ModuleDelete? = coroutineScope {
    val served = kinds.filter { it.plural != null && versionOf(it.group, it.kind) != null }
    val read = served.map { kind -> async { kind.kind to counted(kube, versionOf, kind, namespace) } }.awaitAll()
    val unread = read.filter { it.second == null }.map { it.first }
    val taking = read.mapNotNull { (kind, count) -> if (count == null || count == 0) null else "$kind ($count)" }
    if (unread.isEmpty() && taking.isEmpty()) null else ModuleDelete(unread = unread, warning = if (taking.isEmpty()) null else txt(R.string.delete_reach_namespace, taking.joinToString()))
  }

  /** For the delete of [kind] of [group], which deletes each of its [objects] first: null when none does. All of them may when what they hold cannot be read. */
  suspend fun ofKind(kube: KubeClient, group: String, kind: String, objects: List<JsonObject>): ModuleDelete? {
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
    return if (count == 0) null else ModuleDelete(warning = plural(R.plurals.delete_reach_kind, count, count))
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
