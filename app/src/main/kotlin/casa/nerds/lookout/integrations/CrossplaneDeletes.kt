package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.KindName
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * What goes with an object of Crossplane, told by its shape. The provider of a managed resource
 * holds it with a finalizer and deletes what it stands for outside the cluster, unless its policies
 * say otherwise. A composite takes what it is made of, and a claim its composite.
 */
internal object CrossplaneDeletes {
  /** The policy that allows everything, which a managed resource has by default. */
  private const val EVERYTHING = "*"

  /** What goes with [obj]; null when it is not Crossplane's. */
  fun of(obj: JsonObject): ModuleDelete? =
    when {
      Crossplane.isManaged(obj) -> managed(obj)
      Crossplane.isClaim(obj) -> claim(obj)
      Crossplane.isComposite(obj) -> composite(obj)
      else -> null
    }

  /** What goes with [obj] as soon as its annotation no longer pauses it; null when it is not being deleted, or takes nothing. */
  fun onResume(obj: JsonObject): Txt? = if (obj.text("metadata", "deletionTimestamp") == null || (Crossplane.isManaged(obj) && policies(obj).isEmpty())) null else of(obj)?.warning

  private fun policies(obj: JsonObject): List<String> = (obj.at("spec", "managementPolicies") as? JsonArray)?.mapNotNull { it.text() } ?: listOf(EVERYTHING)

  private fun managed(obj: JsonObject): ModuleDelete {
    val policies = policies(obj)
    val paused = paused(obj, policies.isEmpty())
    if (policies.isNotEmpty() && "Delete" !in policies) {
      val kept =
        when {
          EVERYTHING !in policies -> txt(R.string.delete_crossplane_keeps_policies)
          obj.text("spec", "deletionPolicy") == "Orphan" -> txt(R.string.delete_crossplane_keeps_orphan)
          else -> null
        }
      if (kept != null) return ModuleDelete(note = listOfNotNull(kept, paused).joined("\n"))
    }
    val held = Crossplane.held(obj)
    val warning =
      when {
        held != null -> txt(R.string.delete_crossplane_applied, KindName(held.kind, held.name).text)
        obj.text("kind") == "Release" -> txt(R.string.delete_crossplane_release)
        else -> txt(R.string.delete_crossplane_external, obj.text("metadata", "annotations", EXTERNAL_NAME) ?: obj.text("metadata", "name").orEmpty())
      }
    return ModuleDelete(warning = warning, note = paused, typed = true)
  }

  private fun claim(obj: JsonObject): ModuleDelete {
    val made = obj.text("spec", "resourceRef", "kind") ?: return ModuleDelete(note = paused(obj))
    return ModuleDelete(goes = listOf(KindCount(made, 1)), warning = txt(R.string.delete_crossplane_claim), note = notes(obj), typed = true)
  }

  private fun composite(obj: JsonObject): ModuleDelete {
    val parts = Crossplane.parts(obj)
    // Those of Kubernetes itself are owned as any object is: the sheet counts them so.
    if (parts.all { ResourceTypes.forKind(it.kind)?.group == it.group.orEmpty() }) return ModuleDelete(note = paused(obj))
    val counts = parts.filterNot(::indexed).groupingBy { it.kind }.eachCount().map { KindCount(it.key, it.value) }
    return ModuleDelete(goes = counts.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind }), warning = txt(R.string.delete_crossplane_composite), note = notes(obj), typed = true)
  }

  /** Whether the index of Search holds the kind of [part]: the sheet then counts it among what the composite owns. */
  private fun indexed(part: Ref): Boolean = (ResourceTypes.searchable + ResourceTypes.integrationSearchable).any { it.kind == part.kind && it.group == part.group.orEmpty() }

  private fun notes(obj: JsonObject): Txt = listOfNotNull(txt(R.string.delete_crossplane_except), paused(obj)).joined("\n")

  /** That nothing goes while Crossplane leaves [obj] alone, as its annotation asks or as it has [noPolicy] at all. */
  private fun paused(obj: JsonObject, noPolicy: Boolean = false): Txt? = if (noPolicy || Crossplane.paused(obj)) txt(R.string.delete_crossplane_paused) else null

  private const val EXTERNAL_NAME = "crossplane.io/external-name"
}
