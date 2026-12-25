package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import java.time.Duration
import java.time.Instant

/** Something that does not need a person yet and will: a line of "Coming up" on a quiet Now. */
sealed interface ComingUp {
  /** A Certificate of [group] that ends at [ends], planned to be renewed at [renews]. */
  data class Certificate(val namespace: String, val name: String, val ends: Instant, val renews: Instant?, val group: String) : ComingUp

  /** The client certificate, or the [token], of the kubeconfig, which nothing renews. */
  data class KubeconfigCertificate(val ends: Instant, val token: Boolean = false) : ComingUp

  /**
   * A run planned at [at] of the object [kind] [name], which [group] places when its kind is not
   * a built-in one: the next run of a CronJob, or what an integration schedules (a backup).
   */
  data class Run(val kind: String, val namespace: String, val name: String, val at: Instant, val group: String? = null) : ComingUp

  /** A claim whose volume fills up, [percent] of its bytes used. */
  data class Volume(val namespace: String, val name: String, val percent: Int, val usedBytes: Long, val capacityBytes: Long) : ComingUp
}

/**
 * Something an integration changed in the cluster at [at], or a machine that restarted then: the
 * object [kind] [name] of [group], and what happened to it ([said]), to the ones [alike] too when
 * the line stands for several. A line of "Changed lately" on a quiet Now.
 */
data class Change(val kind: String, val group: String, val namespace: String, val name: String, val said: Txt, val at: Instant, val alike: List<String> = emptyList()) {
  /** The object it was made to. */
  val ref: Ref
    get() = Ref(kind, namespace, name, group)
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
   * The kubeconfig's client certificate or token when it ends within [CERTIFICATE_AHEAD] and is not an item of Now
   * yet. One that lives less is told ahead for a shorter time, as it is flagged: never its whole life.
   */
  fun kubeconfigCertificate(end: CertificateEnd?, now: Instant): ComingUp.KubeconfigCertificate? {
    end ?: return null
    if (end.left(now.epochSecond) != CertificateEnd.Left.Fine) return null
    val ends = Instant.ofEpochSecond(end.expires)
    val ahead = CERTIFICATE_AHEAD.multipliedBy(end.soon.seconds).dividedBy(CertificateEnd.KUBECONFIG_SOON.seconds)
    // Told in days: one that has less than a day left waits for its item.
    return ComingUp.KubeconfigCertificate(ends, end.token).takeIf { Duration.between(now, ends) in Duration.ofDays(1)..ahead }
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

  /** The last change of each object, the newest first: what [PAGE] leaves once "Coming up" has listed [comingUp] lines, from [LATELY_LEAST] to [SHOWN] of them. */
  fun lately(comingUp: Int, vararg changes: List<Change>): Shown<Change> = capped(MachineStart.together(changes.flatMap { it }.sortedByDescending { it.at }.distinctBy { it.ref }), (PAGE - comingUp).coerceIn(LATELY_LEAST, SHOWN))

  private fun <T> capped(lines: List<T>, shown: Int = SHOWN): Shown<T> = Shown(lines.take(shown), (lines.size - shown).coerceAtLeast(0))

  /** Whether a change made at [at] is told at [now]: within [LATELY]. */
  fun recent(at: Instant, now: Instant): Boolean = !at.isAfter(now) && Duration.between(at, now) <= LATELY
}
