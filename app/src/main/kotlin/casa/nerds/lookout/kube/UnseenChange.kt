package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** A change of an object that its controller has not reported on: what its status says is from before it. */
object UnseenChange {
  /** A controller at work writes the status within this, one that waits for what it makes included. */
  private val GRACE: Duration = Duration.ofMinutes(5)

  /** The fields that ask a controller to leave the object as it is. */
  private val STOPS = listOf("suspend", "suspended", "paused")

  /** [state], read from the status of [obj], with that it is from before the last change when it is at [now]. */
  fun told(state: ObjectState, obj: JsonObject, now: Instant): ObjectState {
    val changed = changed(obj, failing = state.health == PageHealth.FAIL)?.takeIf { it.isBefore(now.minus(GRACE)) } ?: return state
    val said = txt(R.string.object_unseen_change, ObjectFacts.ago(changed, now))
    return state.copy(problem = joined("\n", state.problem, said), health = if (state.health == PageHealth.FAIL) PageHealth.FAIL else PageHealth.WARN)
  }

  /**
   * When the spec of [obj] was last written, if its status tells an earlier generation and was not
   * written since; null when it does not. A kind whose status is no subresource gets a new
   * generation with every status too, so nothing is told of one.
   */
  private fun changed(obj: JsonObject, failing: Boolean): Instant? {
    val generation = obj.text("metadata", "generation")?.toLongOrNull() ?: return null
    val observed = obj.text("status", "observedGeneration")?.toLongOrNull() ?: return null
    if (observed >= generation || obj.text("metadata", "deletionTimestamp") != null || STOPS.any { obj.text("spec", it) == "true" }) return null
    if (obj.list("metadata", "managedFields").none { it.text("subresource") == "status" }) return null
    // Flux and others write the generation of the status only once they succeed: that of a failure is on its conditions, if anywhere.
    val conditions = obj.list("status", "conditions").mapNotNull { it.text("observedGeneration")?.toLongOrNull() }
    if (conditions.any { it >= generation } || (failing && conditions.isEmpty())) return null
    val changed = written(obj, "spec") ?: return null
    return changed.takeIf { written(obj, "status")?.isBefore(it) != false }
  }

  private fun written(obj: JsonObject, part: String): Instant? = ManagedFields.last(obj.at("metadata", "managedFields"), part)?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
