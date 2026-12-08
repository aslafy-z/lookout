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

  companion object {
    /**
     * The drift of what [obj], a Kustomization or a HelmRelease, manages. A Kustomization applies
     * its source again at each reconcile. A HelmRelease upgrades only when its chart or values
     * change, unless `spec.driftDetection.mode` is `enabled`; `warn` reports the drift only.
     * Null when the spec says too little to tell.
     */
    fun of(kind: String, obj: JsonObject): FluxDrift? {
      val spec = obj["spec"] as? JsonObject ?: return null
      if (spec.text("suspend") == "true") return Suspended
      val interval = spec.text("interval")?.takeIf { it.isNotEmpty() }
      return when (kind) {
        "Kustomization" -> interval?.let(::Reverted)
        "HelmRelease" ->
          when ((spec["driftDetection"] as? JsonObject)?.text("mode")) {
            "enabled" -> interval?.let(::Reverted)
            "warn" -> Warned
            else -> NextUpgrade
          }
        else -> null
      }
    }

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
