package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/**
 * What goes with a Kustomization or a HelmRelease of Flux. Flux holds both with a finalizer: it
 * deletes what a Kustomization applied when that one prunes, or as its `deletionPolicy` says, and
 * uninstalls the Helm release of a HelmRelease. It leaves all of it when the object is suspended.
 */
internal object FluxDeletes {
  private const val KUSTOMIZATION = "Kustomization"
  private const val RELEASE = "HelmRelease"

  /** What is said of the delete of [kind] of [group] until it is read. A null group (an event names no group) may be Flux's. */
  fun unread(kind: String, group: String?): ModuleDelete? = ModuleDelete(typed = true).takeIf { groupOf(kind).let { it != null && (group == null || group == it) } }

  /** The same read now, of the object at [path]; null when it is not Flux's. */
  suspend fun read(kube: KubeClient, kind: String, path: String): ModuleDelete? =
    kube.raw(path).takeIf { it.at("apiVersion")?.text()?.substringBefore('/') == groupOf(kind) }?.let(::of)

  /** What goes with [obj], a Kustomization or a HelmRelease, as its spec and its status tell. */
  fun of(obj: JsonObject): ModuleDelete = if (obj.at("kind")?.text() == RELEASE) release(obj) else kustomization(obj)

  /** Whether [obj] takes with it something it applied outside of [namespace], anything at all when that is null. */
  fun reaches(obj: JsonObject, namespace: String?): Boolean {
    if (of(obj).goes.isEmpty()) return false
    val away = namespace == null || obj.at("spec", "kubeConfig") != null || listOfNotNull(obj.text("status", "storageNamespace"), obj.text("spec", "targetNamespace")).any { it.isNotEmpty() && it != namespace }
    return away || FluxPages.inventory(obj).orEmpty().any { Reaching.outside(it, namespace) }
  }

  private fun kustomization(obj: JsonObject): ModuleDelete {
    val inventory = FluxPages.inventory(obj).orEmpty()
    if (inventory.isEmpty()) return ModuleDelete()
    val applied = counts(inventory)
    val policy = obj.at("spec", "deletionPolicy")?.text() ?: MIRROR
    val kept =
      when {
        FluxPages.fluxSuspended(obj) -> txt(R.string.delete_flux_keeps_suspended)
        policy == MIRROR -> txt(R.string.delete_flux_keeps_prune).takeIf { obj.at("spec", "prune")?.text() != "true" }
        else -> txt(R.string.delete_flux_keeps_policy, policy).takeIf { policy !in DELETING }
      }
    if (kept != null) return ModuleDelete(stays = applied, note = kept)
    val others = inventory.any { it.group != null && it.group == groupOf(it.kind) }
    return ModuleDelete(goes = applied, warning = txt(if (others) R.string.delete_flux_cascade_others else R.string.delete_flux_cascade), note = txt(R.string.delete_flux_except), typed = true)
  }

  private fun release(obj: JsonObject): ModuleDelete {
    // Where Helm stores the release: helm-controller has none to uninstall without it.
    if (obj.at("status", "storageNamespace")?.text().isNullOrEmpty()) return ModuleDelete()
    val installed = listOf(KindCount("Helm release", 1)) + counts(FluxPages.inventory(obj).orEmpty())
    return if (FluxPages.fluxSuspended(obj)) ModuleDelete(stays = installed, note = txt(R.string.delete_flux_release_keeps))
    else ModuleDelete(goes = installed, warning = txt(R.string.delete_flux_release_cascade), note = txt(R.string.delete_flux_release_except), typed = true)
  }

  private fun groupOf(kind: String): String? =
    when (kind) {
      KUSTOMIZATION -> FluxPages.KUSTOMIZE
      RELEASE -> FluxPages.HELM
      else -> null
    }

  private fun counts(refs: List<Ref>): List<KindCount> =
    refs.groupingBy { it.kind }.eachCount().map { KindCount(it.key, it.value) }.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind })

  /** The policy of a Kustomization that names none: what it applied goes when it prunes. */
  private const val MIRROR = "MirrorPrune"

  /** The policies that delete what was applied whether it prunes or not. */
  private val DELETING = setOf("Delete", "WaitForTermination")
}
