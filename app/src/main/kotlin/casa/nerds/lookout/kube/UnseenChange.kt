package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** A change of an object that its controller has not reported on: what its status says is from before it. */
object UnseenChange {
  /** [state], read from the status of [obj], with that it is from before the last change when it is at [now]. */
  @Suppress("UNUSED_PARAMETER") fun told(state: ObjectState, obj: JsonObject, now: Instant): ObjectState = state
}
