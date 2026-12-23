package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmRelease
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Something that does not need a person yet and will: a line of "Coming up" on a quiet Now. */
sealed interface ComingUp {
  /** A Certificate of [group] that ends at [ends], planned to be renewed at [renews]. */
  data class Certificate(val namespace: String, val name: String, val ends: Instant, val renews: Instant?, val group: String = IntegrationPages.CERT_MANAGER) : ComingUp

  /** The client certificate of the kubeconfig, which nothing renews. */
  data class KubeconfigCertificate(val ends: Instant) : ComingUp

  /**
   * A run planned at [at] of the object [kind] [name], which [group] places when its kind is not
   * a built-in one: the next run of a CronJob, or what an integration schedules (a backup).
   */
  data class Run(val kind: String, val namespace: String, val name: String, val at: Instant, val group: String? = null) : ComingUp

  /** A claim whose volume fills up, [percent] of its bytes used. */
  data class Volume(val namespace: String, val name: String, val percent: Int, val usedBytes: Long, val capacityBytes: Long) : ComingUp
}

/** Something a deploy tool changed in the cluster at [at]: a line of "Changed lately" on a quiet Now. */
sealed interface Change {
  val at: Instant

  /** What an integration changed: the object [kind] [name] of [group], and what happened to it ([said]). */
  data class OfModule(val kind: String, val group: String, val namespace: String, val name: String, val said: Txt, override val at: Instant) : Change

  /** A Helm release took the revision [revision]. */
  data class HelmRevision(val namespace: String, val name: String, val revision: Int, override val at: Instant) : Change
}

/** [shown] of the lines of a section, and how many more it left out. */
data class Shown<T>(val shown: List<T> = emptyList(), val more: Int = 0) {
  val isEmpty: Boolean
    get() = shown.isEmpty()
}

/**
 * What Now tells below "Nothing needs you": what will need a person soon, and what changed
 * lately. Both come from the lists Now reads for its items and tiles, and each line opens the
 * page of what it names.
 */
object QuietNow {

  /** A certificate that ends within this is told ahead. */
  val CERTIFICATE_AHEAD: Duration = Duration.ofDays(30)

  /** A planned run is told this long before it starts. */
  val RUN_AHEAD: Duration = Duration.ofHours(1)

  /** A volume this full, in percent of its bytes, is told ahead of [Attention.VOLUME_WARN]. */
  const val VOLUME_AHEAD = 70

  /** A change older than this is not told. */
  val LATELY: Duration = Duration.ofDays(7)

  /** A section lists this many lines at most, then counts the rest. */
  const val SHOWN = 5

  /** The lines both sections list together, so they fit under the tiles of a phone without a scroll. */
  const val PAGE = 6

  /** "Changed lately" keeps this many lines whatever "Coming up" lists. */
  const val LATELY_LEAST = 2

  /**
   * The Certificates of a list answer (its `items`) that end within [CERTIFICATE_AHEAD] and are
   * not an item of Now ([IntegrationPages.certificateTrouble]), the first to end first.
   */
  fun certificates(items: List<JsonObject>, now: Instant): List<ComingUp.Certificate> =
    items
      .mapNotNull { o ->
        val ends = time(o, "notAfter") ?: return@mapNotNull null
        if (Duration.between(now, ends) > CERTIFICATE_AHEAD || IntegrationPages.certificateTrouble(o, now) != null) return@mapNotNull null
        val meta = o["metadata"] as? JsonObject
        fun field(key: String) = (meta?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
        ComingUp.Certificate(field("namespace"), field("name"), ends, time(o, "renewalTime")?.takeIf { it.isAfter(now) })
      }
      .sortedWith(compareBy({ it.ends }, { it.namespace }, { it.name }))

  /** The kubeconfig's client certificate when it ends within [CERTIFICATE_AHEAD] and is not an item of Now yet. */
  fun kubeconfigCertificate(end: CertificateEnd?, now: Instant): ComingUp.KubeconfigCertificate? {
    end ?: return null
    if (end.left(now.epochSecond) != CertificateEnd.Left.Fine) return null
    val ends = Instant.ofEpochSecond(end.expires)
    return ComingUp.KubeconfigCertificate(ends).takeIf { Duration.between(now, ends) <= CERTIFICATE_AHEAD }
  }

  /** The claims of [use] from [VOLUME_AHEAD] % full that are not an item of Now ([Attention.volumes]), the fullest first. */
  fun volumes(use: VolumeUse): List<ComingUp.Volume> {
    val listed = Attention.volumes(use).mapTo(mutableSetOf()) { (it as AttentionItem.VolumeFilling).let { v -> v.namespace to v.name } }
    return use.fills.values
      .filter { !it.shared && it.percent >= VOLUME_AHEAD && (it.namespace to it.claim) !in listed }
      .map { ComingUp.Volume(it.namespace, it.claim, it.percent.toInt(), it.usedBytes, it.capacityBytes) }
      .sortedWith(compareBy({ -it.percent }, { it.namespace }, { it.name }))
  }

  /**
   * What has a date first, the soonest first, then the volumes: [SHOWN] lines of them. [runs]
   * are the planned runs of every source that has some (CronJobs, the schedules of an
   * integration), each within [RUN_AHEAD] when its source found it; the ones [now] has passed
   * are left out.
   */
  fun comingUp(kubeconfig: ComingUp.KubeconfigCertificate?, certificates: List<ComingUp.Certificate>, volumes: List<ComingUp.Volume>, runs: List<ComingUp.Run> = emptyList(), now: Instant = Instant.MIN): Shown<ComingUp> {
    val dated =
      (listOfNotNull<ComingUp>(kubeconfig) + certificates + runs.filter { it.at.isAfter(now) }).sortedBy {
        when (it) {
          is ComingUp.Certificate -> it.ends
          is ComingUp.KubeconfigCertificate -> it.ends
          is ComingUp.Run -> it.at
          is ComingUp.Volume -> Instant.MAX
        }
      }
    return capped(dated + volumes)
  }

  /**
   * The last sync of each app that succeeded within [LATELY]: the end of its last operation, or
   * the last entry of its history when the app keeps no operation.
   */
  fun argoSyncs(apps: List<ArgoApp>, now: Instant): List<Change.OfModule> =
    apps.mapNotNull { app ->
      val last = app.status.history.lastOrNull()
      val at = (app.status.operationState?.takeIf { it.phase == "Succeeded" }?.finishedAt ?: last?.deployedAt)?.let(::instant) ?: return@mapNotNull null
      if (!recent(at, now)) return@mapNotNull null
      val revision = (last?.revision ?: app.status.sync.revision)?.takeIf { it.isNotBlank() }?.let(::shortRevision)
      Change.OfModule("Application", KnownVersions.ARGO, app.metadata.namespace, app.metadata.name, revision?.let { txt(R.string.now_change_argo_revision, it) } ?: txt(R.string.now_change_argo), at)
    }

  /** The releases whose latest revision is deployed and was written within [LATELY]. */
  fun helmRevisions(releases: List<HelmRelease>, now: Instant): List<Change.HelmRevision> =
    releases.mapNotNull { r ->
      val at = r.latest.modifiedAt?.takeIf { r.latest.status == Helm.DEPLOYED && recent(it, now) } ?: return@mapNotNull null
      Change.HelmRevision(r.namespace, r.name, r.latest.revision, at)
    }

  /** The newest first: what [PAGE] leaves once "Coming up" has listed [comingUp] lines, from [LATELY_LEAST] to [SHOWN] of them. */
  fun lately(comingUp: Int, vararg changes: List<Change>): Shown<Change> = capped(changes.flatMap { it }.sortedByDescending { it.at }, (PAGE - comingUp).coerceIn(LATELY_LEAST, SHOWN))

  private fun <T> capped(lines: List<T>, shown: Int = SHOWN): Shown<T> = Shown(lines.take(shown), (lines.size - shown).coerceAtLeast(0))

  private fun recent(at: Instant, now: Instant) = !at.isAfter(now) && Duration.between(at, now) <= LATELY

  /** A Git commit as its first seven characters; a tag, a branch or a chart version as it is. */
  private fun shortRevision(revision: String): String = if (COMMIT.matches(revision)) revision.take(7) else revision

  private val COMMIT = Regex("[0-9a-f]{40}")

  private fun time(obj: JsonObject, field: String): Instant? = (((obj["status"] as? JsonObject)?.get(field)) as? JsonPrimitive)?.contentOrNull?.let(::instant)

  private fun instant(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()
}
