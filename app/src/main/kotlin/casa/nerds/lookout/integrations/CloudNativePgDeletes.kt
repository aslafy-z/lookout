package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/**
 * What goes with an object that declares something inside PostgreSQL ([CloudNativePgPages.DECLARED]):
 * the operator drops it there when the object's reclaim policy is `delete`, and leaves it by default.
 */
internal object CloudNativePgDeletes {
  private const val DATABASE = "Database"

  /** What is said of the delete of [kind] of [group] until it is read. A null group (an event names no group) may be the operator's. */
  fun unread(kind: String, group: String?): ModuleDelete? =
    ModuleDelete(typed = kind == DATABASE).takeIf { kind in CloudNativePgPages.DECLARED && (group == null || group == CloudNativePgPages.GROUP) }

  /** The same read now, of the object at [path]; null when it is not the operator's. */
  suspend fun read(kube: KubeClient, kind: String, path: String): ModuleDelete? =
    kube.raw(path).takeIf { it.text("apiVersion")?.substringBefore('/') == CloudNativePgPages.GROUP }?.let { of(kind, it) }

  /** What goes with [obj], a [kind]. One the operator never applied has nothing of its own in PostgreSQL. */
  fun of(kind: String, obj: JsonObject): ModuleDelete {
    if (obj.text("status", "observedGeneration") == null) return ModuleDelete()
    val word = kind.lowercase()
    val name = obj.text("spec", "name").orEmpty()
    return when {
      obj.text("spec", "${word}ReclaimPolicy") != "delete" -> ModuleDelete(note = txt(R.string.delete_cnpg_keeps, word, name, "${word}ReclaimPolicy"))
      kind == DATABASE -> ModuleDelete(warning = txt(R.string.delete_cnpg_database, name), typed = true)
      else -> ModuleDelete(warning = txt(R.string.delete_cnpg_replication, word, name))
    }
  }
}
