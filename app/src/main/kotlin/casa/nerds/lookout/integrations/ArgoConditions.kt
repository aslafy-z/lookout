package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ConditionReading
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.kube.Verdict
import casa.nerds.lookout.text.txt
import java.time.Instant

/** What Argo CD reports about an app, read as the conditions of every other object. */
object ArgoConditions {
  /** The conditions of an app, worst first: an error breaks it, a warning asks for a look. They have no status; one is there while it holds. */
  fun readings(conditions: List<ArgoCondition>): List<ConditionReading> =
    ConditionReadings.sorted(
      conditions.map { c ->
        ConditionReading(c.type, "", if (Argo.isError(c)) Verdict.BROKEN else Verdict.LOOK, TITLES[c.type]?.let(::txt), null, c.message.ifBlank { null }, c.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() })
      }
    )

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
