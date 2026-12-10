package casa.nerds.lookout.integrations

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What Flux does with a live edit to an object a Kustomization or a HelmRelease manages. */
sealed interface FluxDrift {
  /** Applied again at each reconcile, every [interval] as the spec writes it: the edit gets reverted then. */
  data class Reverted(val interval: String) : FluxDrift

  /** A HelmRelease whose drift detection only warns: Flux reports the edit, which stays until the next upgrade. */
  data object Warned : FluxDrift

  /** A HelmRelease without drift detection: the edit stays until an upgrade (a new chart or new values). */
  data object NextUpgrade : FluxDrift

  /** Suspended: Flux applies nothing until it resumes. */
  data object Suspended : FluxDrift

  /**
   * An object its Kustomization no longer applies: marked `kustomize.toolkit.fluxcd.io/reconcile:
   * disabled` or `kustomize.toolkit.fluxcd.io/ssa: Ignore`. The edit stays.
   */
  data object Left : FluxDrift

  companion object {
    /**
     * The drift of what [obj], a Kustomization or a HelmRelease, manages. A Kustomization applies
     * its source again at each reconcile. A HelmRelease upgrades only when its chart or values
     * change, unless `spec.driftDetection.mode` is `enabled`; `warn` reports the drift only.
     * The managed object's own [labels] and [annotations] can take it out of either: Flux reads
     * these marks on the live object, in both, whatever their case. `ssa: IfNotPresent` is left
     * out: Flux reads it only in Git, which a mark added to the live object does not change.
     * Suspended reverts on resuming only what would be reverted running. Null when the spec says
     * too little to tell.
     */
    fun of(kind: String, obj: JsonObject, labels: Map<String, String> = emptyMap(), annotations: Map<String, String> = emptyMap()): FluxDrift? {
      val spec = obj["spec"] as? JsonObject ?: return null
      fun marked(key: String, vararg values: String) = listOf(labels[key], annotations[key]).any { v -> values.any { it.equals(v, ignoreCase = true) } }
      val suspended = spec.text("suspend") == "true"
      val interval = spec.text("interval")?.takeIf { it.isNotEmpty() }
      return when (kind) {
        "Kustomization" ->
          when {
            marked(RECONCILE, "disabled") || marked(SSA, "Ignore") -> Left
            suspended -> Suspended
            else -> interval?.let(::Reverted)
          }
        "HelmRelease" ->
          when ((spec["driftDetection"] as? JsonObject)?.text("mode")?.takeUnless { marked(DRIFT_DETECTION, "disabled") }) {
            "enabled" -> if (suspended) Suspended else interval?.let(::Reverted)
            "warn" -> Warned
            else -> NextUpgrade
          }
        else -> null
      }
    }

    private const val RECONCILE = "kustomize.toolkit.fluxcd.io/reconcile"
    private const val SSA = "kustomize.toolkit.fluxcd.io/ssa"
    private const val DRIFT_DETECTION = "helm.toolkit.fluxcd.io/driftDetection"

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    /** Where a [kind] of Flux is served, for a read of the one that manages an object. */
    fun plural(kind: String): String? =
      when (kind) {
        "Kustomization" -> "kustomizations"
        "HelmRelease" -> "helmreleases"
        else -> null
      }
  }
}
