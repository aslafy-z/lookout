package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** When a change of the pod template of a workload reaches its pods. */
enum class TemplateReach {
  /** Its controller replaces them, as its update strategy says. */
  ROLLOUT,

  /** Its rollouts are paused: once they are resumed. */
  ONCE_RESUMED,

  /** Its update strategy is `OnDelete`: each one once somebody deletes it. */
  ONCE_DELETED;

  companion object {
    fun of(workload: JsonObject): TemplateReach =
      when {
        workload.text("spec", "paused") == "true" -> ONCE_RESUMED
        workload.text("spec", "updateStrategy", "type") == "OnDelete" -> ONCE_DELETED
        else -> ROLLOUT
      }
  }
}
