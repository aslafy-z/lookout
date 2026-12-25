package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindName
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.OffsetDateTime

/**
 * What Argo CD waits to delete until a person approves it: an object that asks for it, by its own
 * sync options or those of its app (`Prune=confirm`, `Delete=confirm`).
 */
sealed interface ArgoApproval {
  /** When what waits was started, as the app writes it. An approval of that very time is taken, and holds for nothing that starts later. */
  val since: String

  /** The sync that started then stops at its prune: [first], as `pvc/data`, and [more] objects ask for the approval. */
  data class Prune(override val since: String, val first: String, val more: Int = 0) : ArgoApproval {
    val asks: Txt
      get() = if (more == 0) raw(first) else txt(R.string.now_argo_objects, first, more)
  }

  /** The app was deleted then, and stays with what it deployed. */
  data class Deletion(override val since: String) : ArgoApproval
}

/** Tells what an app waits on a person to approve. */
object ArgoApprovals {
  /** The approval, on the app: the time it is of. */
  const val APPROVED = "argocd.argoproj.io/deletion-approved"

  /** How the message starts, with a capital up to Argo CD 3.3. */
  private const val WAITS = "waiting for pruning confirmation of "

  /** The first object of the message, `apps/Deployment/web` (`apps/v1/Deployment/web` up to 3.3), and how many more there are. */
  private val OBJECTS = Regex("""(?:[^/\s]*/){1,2}([^/\s]+)/(\S+)(?: and (\d+) more \w+)?""")

  /** What [app] waits for an approval of, null when it waits for none or has it. */
  fun asked(app: ArgoApp): ArgoApproval? = (deletion(app) ?: prune(app))?.takeUnless { approved(app, it.since) }

  /** Whether [message], of an operation, says that it waits for an approval. */
  fun waits(message: String?): Boolean = message?.startsWith(WAITS, ignoreCase = true) == true

  /** What [approval] waits for, in a line of Now. */
  fun said(approval: ArgoApproval): Txt =
    when (approval) {
      is ArgoApproval.Prune -> txt(R.string.now_argo_approval_prune, approval.asks)
      is ArgoApproval.Deletion -> txt(R.string.now_argo_approval_deletion)
    }

  private fun prune(app: ArgoApp): ArgoApproval? {
    val operation = app.status.operationState?.takeIf { it.phase == "Running" && waits(it.message) } ?: return null
    val since = operation.startedAt ?: return null
    val objects = operation.message.orEmpty().drop(WAITS.length).trim()
    val (kind, name, more) = OBJECTS.matchEntire(objects)?.destructured ?: return ArgoApproval.Prune(since, objects)
    return ArgoApproval.Prune(since, KindName(kind, name).text, more.toIntOrNull() ?: 0)
  }

  /** Argo CD writes nothing on an app whose deletion waits: it is told from the objects that ask for an approval. */
  private fun deletion(app: ArgoApp): ArgoApproval? {
    val since = app.metadata.deletionTimestamp ?: return null
    return if (ArgoDeletes.takesAll(app.metadata.finalizers) && app.status.resources.any { it.requiresDeletionConfirmation }) ArgoApproval.Deletion(since) else null
  }

  private fun approved(app: ArgoApp, since: String): Boolean {
    val given = app.metadata.annotations[APPROVED]?.let(::time) ?: return false
    return time(since)?.let { !given.isBefore(it) } == true
  }

  private fun time(text: String): Instant? = runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
}
