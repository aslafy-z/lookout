package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * A condition of an app. Unlike those of other objects it has no status: it is there while
 * something is wrong. [title] says what in Lookout's words, null for a type Lookout does not
 * know; [line] is what to read first under it, [message] all Argo CD says, null when [line] and
 * [title] say it already.
 */
data class ArgoProblem(val type: String, val error: Boolean, val title: Txt?, val line: Txt?, val message: String?, val since: Instant?)

/** What Argo CD reports about an app. */
object ArgoConditions {
  /** The problems of an app, errors first, the newest first within each. */
  fun problems(app: ArgoApp): List<ArgoProblem> =
    app.status.conditions.map { read(it, app) }.sortedWith(compareByDescending<ArgoProblem> { it.error }.thenByDescending { it.since ?: Instant.EPOCH })

  private fun read(c: ArgoCondition, app: ArgoApp): ArgoProblem {
    val since = c.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val orphans = if (c.type == ORPHANED) ArgoManaged.reportedOrphans(app) else null
    if (orphans != null) return ArgoProblem(c.type, false, plural(R.plurals.argo_orphaned, orphans, orphans), txt(R.string.argo_orphaned_line), null, since)
    val message = c.message.trim().ifEmpty { null }
    return ArgoProblem(c.type, Argo.isError(c), TITLES[c.type]?.let(::txt), message?.let { raw(cause(it)) }, message, since)
  }

  /**
   * The part of [message] that says what went wrong. Argo CD puts the steps it went through
   * before it, and Helm the whole command it ran, so the cause comes last, after hundreds of
   * characters. The whole message when nothing known wraps it.
   */
  fun cause(message: String): String {
    var m = message.trim().removeSuffix(HELM_HINT).trim()
    m = EXIT.findAll(m).lastOrNull()?.let { m.substring(it.range.last + 1) } ?: m
    // A template that fails inside another: the innermost is where the fault is.
    m = m.substringAfterLast(INCLUDE)
    while (true) {
      val wrapper = WRAPPERS.firstNotNullOfOrNull { it.matchAt(m, 0) } ?: break
      m = m.substring(wrapper.range.last + 1)
    }
    // The template's name is that of the file before it.
    return m.replace(EXECUTING, "").trim().ifEmpty { message.trim() }
  }

  /** The warning of objects in an app's namespace that no app manages. */
  const val ORPHANED = "OrphanedResourceWarning"

  private const val HELM_HINT = "Use --debug flag to render out invalid YAML"
  private const val INCLUDE = "error calling include: "
  private val EXIT = Regex("""exit status \d+:\s*""")
  private val EXECUTING = Regex(""" executing "[^"]*"""")

  /** What comes before the cause, each ending where the next one starts. */
  private val WRAPPERS =
    listOf(
        """Failed to load (target|live) state:\s*""",
        """failed to generate manifest for source \d+ of \d+:\s*""",
        """rpc error: code = \w+ desc =\s*""",
        """Manifest generation error \(cached\):\s*""",
        """failed to execute helm template command:\s*""",
        """Failed last sync attempt to (\[[^\]]*]|[^:\s]*):\s*""",
        """one or more (synchronization tasks completed unsuccessfully|objects failed to apply), reason:\s*""",
        """Error:\s*""",
        """template:\s*""",
      )
      .map(::Regex)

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
