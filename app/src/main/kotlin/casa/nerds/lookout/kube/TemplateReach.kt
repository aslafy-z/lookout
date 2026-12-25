package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** When a change of the pod template of a workload reaches its pods. */
enum class TemplateReach {
  /** Its controller replaces them, as its update strategy says. */
  ROLLOUT,

  /** Its strategy is `Recreate`: all at once, the new ones made only when the last of the others is gone. */
  ALL_AT_ONCE,

  /** Its update strategy has a `partition`: only those from that ordinal up, none when it has fewer. */
  FROM_PARTITION,

  /** Its rollouts are paused: once they are resumed. */
  ONCE_RESUMED,

  /** Its update strategy is `OnDelete`: each one once somebody deletes it. */
  ONCE_DELETED;

  companion object {
    private const val RECREATE = "Recreate"

    fun of(workload: JsonObject): TemplateReach =
      when {
        workload.text("spec", "paused") == "true" -> ONCE_RESUMED
        workload.text("spec", "updateStrategy", "type") == "OnDelete" -> ONCE_DELETED
        // A Deployment, or a StatefulSet since Kubernetes 1.38.
        workload.text("spec", "strategy", "type") == RECREATE || workload.text("spec", "updateStrategy", "type") == RECREATE -> ALL_AT_ONCE
        (workload.text("spec", "updateStrategy", "rollingUpdate", "partition")?.toIntOrNull() ?: 0) > 0 -> FROM_PARTITION
        else -> ROLLOUT
      }
  }
}
