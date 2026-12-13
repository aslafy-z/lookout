package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.saidFailure
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/** What Argo CD reports about an app, told as every other problem is: a notice of its tone. */
object ArgoConditions {
  /**
   * The notice of [condition]: an error is red, a warning amber. Its title says what the condition
   * means when its type is known and is the type otherwise; the body starts with the type and how
   * long ago it came, then Argo CD's message. An error's message goes into an issue or a search:
   * the body is cut to a few lines and the message stays whole, to copy, as the technical
   * details. A warning is read where it shows, whole. Both are strips in the flow of the
   * Overview ([Scope.CONDITION]): one line each until tapped, so the app's resources and its
   * last sync stay in sight under them.
   */
  fun notice(condition: ArgoCondition, now: Instant): Notice {
    val since = condition.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { ObjectFacts.ago(it, now) }
    val known = TITLES[condition.type]
    // A type with no words of Lookout's is the title: the body does not say it again.
    val title = known?.let(::txt) ?: raw(condition.type)
    val head = joined(", ", raw(condition.type).takeIf { known != null }, since)
    val body = if (condition.message.isBlank()) head else listOfNotNull(head, raw(condition.message)).joined(": ")
    val error = Argo.isError(condition)
    return if (error && condition.message.isNotBlank()) saidFailure(title, raw(condition.message), body!!, scope = Scope.CONDITION)
    else if (error) Notice(Cause.FAILED, title, body, tone = Tone.CRITICAL, recovery = Recovery.PERSON, scope = Scope.CONDITION)
    else Notice(Cause.INFO, title, body, tone = Tone.CAUTION, recovery = Recovery.PERSON, scope = Scope.CONDITION)
  }

  /** The warning of objects in an app's namespace that no app manages. */
  const val ORPHANED = "OrphanedResourceWarning"

  /** The condition types of Argo CD, in Lookout's words. */
  private val TITLES =
    mapOf(
      "ComparisonError" to R.string.argo_condition_comparison,
      "InvalidSpecError" to R.string.argo_condition_invalid_spec,
      "SyncError" to R.string.argo_condition_sync,
      "DeletionError" to R.string.argo_condition_deletion,
      "SharedResourceWarning" to R.string.argo_condition_shared,
      "RepeatedResourceWarning" to R.string.argo_condition_repeated,
      ORPHANED to R.string.argo_condition_orphaned,
      "ExcludedResourceWarning" to R.string.argo_condition_excluded,
    )
}
