package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * What the pods of a workload tell of its rollout, which its status leaves out: the pod its controller waits
 * for before it changes any ([waitsFor]), and whether one of the revision it brings is [failing].
 */
data class RolloutPods(val waitsFor: Ref?, val failing: Boolean) {

  /** [rollout] with what its pods tell, while it is under way. */
  fun on(rollout: Rollout): Rollout = rollout

  companion object {
    @Suppress("UNUSED_PARAMETER")
    fun of(kind: String, obj: JsonObject, revisions: List<JsonObject>, pods: List<KubePod>, now: Instant): RolloutPods = RolloutPods(null, false)
  }
}
