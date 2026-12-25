package casa.nerds.lookout.data

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant

/** Why a person sees a notice: picks its icon. Never its color alone ([Tone]) nor its actions ([Recovery]). */
enum class Cause {
  /** The way to a server is broken: offline, a name that does not resolve, no answer, refused, a handshake. */
  DISCONNECTED,

  /** The server answered that who asks may not do this: credentials, a certificate, a 403. */
  DENIED,

  /** A change turned down: by the server (admission, validation, a conflict) or by a guard of Lookout before it left. */
  REJECTED,

  /** Something broke on the way or on the server and it is not a refusal: a 5xx, a failure of no known kind. */
  FAILED,

  /** Something else keeps the object as its source says (an Argo CD app, a Flux object, a Helm release). */
  MANAGED,

  INFO,
  SUCCESS,
}

/** How loud a notice is: the only input to its color, independent of [Recovery]. */
enum class Tone {
  /** Gray: a fact, such as a role that may not read nodes. */
  NEUTRAL,

  /** What a write answered, just after it. */
  POSITIVE,

  /** Shown, but old or incomplete; or blocked by what may pass. */
  CAUTION,

  /** Blocked until a person changes something, or a change that did not happen. */
  CRITICAL,
}

/** Who or what can change the outcome, which picks the [Fix]es; independent of [Tone]. */
enum class Recovery {
  /** Lookout reads again by itself; Retry only makes it sooner. */
  AUTOMATIC,

  /** Asking again may pass, and nothing asks by itself. */
  RETRY,

  /** A person has to change something first: credentials, a role, the request. */
  PERSON,

  /** Nothing to recover: a fact, a result. */
  NONE,
}

/** How current the content beside a notice is. */
sealed interface Freshness {
  /** Read just now: nothing to say about its age. */
  data object Live : Freshness

  /** The last content read stays on screen; [since] is when it was read. */
  data class Stale(val since: Instant) : Freshness

  /** The last state of what is not there any more: no read will bring a newer one, and the notice leads with that. */
  data object Last : Freshness

  /** Nothing was read: the notice takes the room of the content. */
  data object Missing : Freshness
}

/** Where the cause lives, which is where its notice shows, once. */
enum class Scope {
  /** A whole page, or every page of a cluster (its connection). */
  PAGE,

  /** A part of a page: a tab, a chart, a card, a section. */
  SECTION,

  /** One row of a list. */
  ROW,

  /** A change asked from a sheet. */
  OPERATION,

  /** The object a page shows: its state and what is wrong with it. */
  STATE,
}

/** The footprints of one anatomy: three for what needs a look, [NOTE] for a fact or an expected result. */
enum class Presentation { EXPANDED, COMPACT, INLINE, NOTE }

/** The icon of a notice, drawn from its coverage, then its freshness, then its cause. */
enum class Glyph { STALE, DISCONNECTED, DENIED, REJECTED, FAILED, PARTIAL, MANAGED, INFO, SUCCESS }

/** What can be done about a notice; the first is the primary one. A screen shows those it can do. */
enum class Fix {
  RETRY,

  /** Reads the live state again before anything is sent again: after a change whose outcome is not known. */
  RECHECK,

  /** The cluster page, where a cluster that signs people in is signed in again. */
  SIGN_IN,

  /** The cluster page, where a new kubeconfig is imported. */
  CLUSTER_SETTINGS,

  /** The Talos page, where a new talosconfig is imported. */
  TALOS_SETTINGS,

  /** Android's VPN settings, for a server that a VPN reaches and none is on. */
  VPN_SETTINGS,

  /** Android's date and time settings, for a clock that is wrong. */
  DATE_SETTINGS,

  /** The cluster page's Access section: what these credentials may read. */
  SEE_ACCESS,

  /** Opens what the notice names ([Notice.source]). */
  OPEN,

  /** The Resources tab of the page, on those that need a look. */
  RESOURCES,

  /** The form of the memory limit of the container that was killed for it. */
  MEMORY_LIMIT,

  /** The log of the run that crashed, of a container that runs again. */
  CRASH_LOG,

  /** Android's "Install unknown apps" page for Lookout. */
  ALLOW_INSTALLS,

  /** Android's security settings, where a Samsung phone keeps Auto Blocker. */
  SECURITY_SETTINGS,

  /** The GitHub page of the release, with its APK. */
  RELEASE_PAGE,
}

/** Where a cause comes from, for [place]: two notices with one source and one cause are one problem told twice. [name] is how a fix names it. */
data class Source(val id: String, val name: Txt = Txt.Raw(id))

/**
 * One piece of feedback. [title] is short ("Connection timed out"), [body] the explanation and
 * its next step, [detail] what the server or the client said, kept whole. [parts] are the
 * children of a partial result, each with its own cause. An [excerpt] body is cut to a few
 * lines: it starts what the [detail] holds whole, a failure in the cluster's own words, and
 * gives it its place once that is open. What it
 * tells has been so [since] then, when that is known.
 */
data class Notice(
  val cause: Cause,
  val title: Txt,
  val body: Txt? = null,
  val detail: Txt? = null,
  val tone: Tone = defaultTone(cause),
  val recovery: Recovery = defaultRecovery(cause),
  val freshness: Freshness = Freshness.Live,
  val scope: Scope = Scope.PAGE,
  val source: Source? = null,
  val fixes: List<Fix> = emptyList(),
  val parts: List<Notice> = emptyList(),
  val excerpt: Boolean = false,
  val since: Instant? = null,
) {
  /** The tone a notice is drawn in: a partial result takes the loudest of its parts. */
  val loudest: Tone
    get() = (parts.map { it.tone } + tone).max()

  /** Whether the [detail] says more than what already shows: an [excerpt] that holds it and is not [cut] is all of it. */
  fun hasMore(cut: Boolean): Boolean = detail != null && (!excerpt || cut || body != detail && (body as? Txt.Join)?.parts?.contains(detail) != true)

  val glyph: Glyph
    get() =
      when {
        parts.isNotEmpty() -> Glyph.PARTIAL
        freshness is Freshness.Stale -> Glyph.STALE
        else ->
          when (cause) {
            Cause.DISCONNECTED -> Glyph.DISCONNECTED
            Cause.DENIED -> Glyph.DENIED
            Cause.REJECTED -> Glyph.REJECTED
            Cause.FAILED -> Glyph.FAILED
            Cause.MANAGED -> Glyph.MANAGED
            Cause.INFO -> Glyph.INFO
            Cause.SUCCESS -> Glyph.SUCCESS
          }
      }

  /** A fact, or a result the person expects, that asks nothing: it may open what it names (the thing, or the access), nothing more. */
  val informational: Boolean
    get() = parts.isEmpty() && recovery == Recovery.NONE && tone <= Tone.POSITIVE && fixes.all { it == Fix.OPEN || it == Fix.SEE_ACCESS }

  /**
   * The footprint, which follows from what the notice stands for and never from the caller: a
   * page with nothing to show, a change in a sheet and the state of an object get the whole anatomy, a page that keeps
   * its last content and a condition of the object it shows a strip, a part of a page or a row
   * stays in its host. An informational
   * notice is one line at any scope but a row, whose own line already is one.
   */
  val presentation: Presentation
    get() =
      when {
        informational && scope != Scope.ROW -> Presentation.NOTE
        scope == Scope.OPERATION || scope == Scope.STATE -> Presentation.EXPANDED
        scope == Scope.PAGE -> if (freshness is Freshness.Stale || freshness == Freshness.Last) Presentation.COMPACT else Presentation.EXPANDED
        else -> Presentation.INLINE
      }

  /** The same cause over content read at [since] that stays on screen: never quieter than a caution. */
  fun stale(since: Instant): Notice = copy(freshness = Freshness.Stale(since), tone = maxOf(tone, Tone.CAUTION))
}

/**
 * A failure the cluster told in its own words, [said], too long for a line: [title] says it in
 * Lookout's words, [body] (the start of [said] unless given, null when [title] says it all) is cut
 * to a few lines under it, and [said] stays whole as the technical details. A person has to act on it; nothing reads it away.
 */
fun saidFailure(title: Txt, said: Txt, body: Txt? = said, tone: Tone = Tone.CRITICAL, cause: Cause = Cause.FAILED, scope: Scope = Scope.PAGE): Notice =
  Notice(cause, title, body, said, tone = tone, recovery = Recovery.PERSON, scope = scope, excerpt = true)

fun defaultTone(cause: Cause): Tone =
  when (cause) {
    Cause.SUCCESS -> Tone.POSITIVE
    Cause.INFO, Cause.MANAGED -> Tone.NEUTRAL
    Cause.REJECTED -> Tone.CRITICAL
    Cause.DISCONNECTED, Cause.DENIED, Cause.FAILED -> Tone.CAUTION
  }

fun defaultRecovery(cause: Cause): Recovery =
  when (cause) {
    Cause.DISCONNECTED, Cause.FAILED -> Recovery.AUTOMATIC
    Cause.DENIED, Cause.REJECTED -> Recovery.PERSON
    Cause.MANAGED, Cause.INFO, Cause.SUCCESS -> Recovery.NONE
  }

/**
 * The notice of a failure of this kind, without its words: its cause, its title, its tone and
 * what helps. The way or the server failing is amber and passes by itself (Retry makes it
 * sooner); a refusal of the credentials or of the server's certificate is red until a person
 * imports a new config or signs in; a role that may not read something is gray, a fact of the
 * credentials rather than a fault.
 */
fun FailureKind.toNotice(): Notice {
  val (cause, tone, recovery) =
    when (this) {
      FailureKind.OFFLINE, FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER -> Triple(Cause.DISCONNECTED, Tone.CAUTION, Recovery.AUTOMATIC)
      FailureKind.SERVER, FailureKind.KUBELET, FailureKind.OTHER -> Triple(Cause.FAILED, Tone.CAUTION, Recovery.AUTOMATIC)
      FailureKind.TLS -> Triple(Cause.DISCONNECTED, Tone.CRITICAL, Recovery.PERSON)
      FailureKind.FORBIDDEN -> Triple(Cause.DENIED, Tone.NEUTRAL, Recovery.PERSON)
      FailureKind.IMPERSONATION -> Triple(Cause.DENIED, Tone.CRITICAL, Recovery.PERSON)
      // Turned down by Lookout before it left: a setting to change, not a refusal of the server.
      FailureKind.ACT_AS_INVALID -> Triple(Cause.REJECTED, Tone.CRITICAL, Recovery.PERSON)
      FailureKind.UNTRUSTED,
      FailureKind.WRONG_NAME,
      FailureKind.SERVER_EXPIRED,
      FailureKind.CLOCK_LATE,
      FailureKind.CLIENT_REFUSED,
      FailureKind.CERTIFICATE_ENDED,
      FailureKind.CREDENTIALS,
      FailureKind.SIGN_IN,
      FailureKind.TALOS_CREDENTIALS -> Triple(Cause.DENIED, Tone.CRITICAL, Recovery.PERSON)
    }
  // What Lookout reads again by itself, Retry makes sooner; what a person mends opens where it is mended.
  val fixes =
    when {
      // Nothing at the address, or a name that does not resolve: the address may be wrong as much as the way.
      this == FailureKind.REFUSED || this == FailureKind.NO_NAME -> listOf(Fix.RETRY, Fix.CLUSTER_SETTINGS)
      recovery == Recovery.AUTOMATIC -> listOf(Fix.RETRY)
      this == FailureKind.CLOCK_LATE -> listOf(Fix.DATE_SETTINGS, Fix.RETRY)
      // Mended on the cluster or on the way to it: here there is only to ask again.
      this == FailureKind.SERVER_EXPIRED || this == FailureKind.TLS -> listOf(Fix.RETRY)
      this == FailureKind.SIGN_IN -> listOf(Fix.SIGN_IN)
      this == FailureKind.TALOS_CREDENTIALS -> listOf(Fix.TALOS_SETTINGS)
      this == FailureKind.FORBIDDEN -> listOf(Fix.SEE_ACCESS)
      else -> listOf(Fix.CLUSTER_SETTINGS)
    }
  return Notice(cause, txt(title), tone = tone, recovery = recovery, fixes = fixes)
}

/**
 * This notice on a page that reads the Talos API: its credentials are the talosconfig's, mended
 * on the Talos page, and the cluster's access (Kubernetes roles) says nothing of a Talos role.
 */
fun Notice.onTalos(): Notice = copy(fixes = fixes.map { if (it == Fix.CLUSTER_SETTINGS || it == Fix.SIGN_IN) Fix.TALOS_SETTINGS else it }.filter { it != Fix.SEE_ACCESS }.distinct())

@get:StringRes
private val FailureKind.title: Int
  get() =
    when (this) {
      FailureKind.OFFLINE -> R.string.notice_offline
      FailureKind.NO_NAME -> R.string.notice_no_name
      FailureKind.REFUSED -> R.string.notice_refused
      FailureKind.NO_ANSWER -> R.string.notice_no_answer
      FailureKind.UNTRUSTED -> R.string.notice_untrusted
      FailureKind.WRONG_NAME -> R.string.notice_wrong_name
      FailureKind.SERVER_EXPIRED -> R.string.notice_server_expired
      FailureKind.CLOCK_LATE -> R.string.notice_clock_late
      FailureKind.TLS -> R.string.notice_tls
      FailureKind.CLIENT_REFUSED -> R.string.notice_client_refused
      FailureKind.CERTIFICATE_ENDED -> R.string.notice_certificate_ended
      FailureKind.SIGN_IN -> R.string.notice_sign_in
      FailureKind.CREDENTIALS -> R.string.notice_credentials
      FailureKind.TALOS_CREDENTIALS -> R.string.notice_talos_credentials
      FailureKind.FORBIDDEN -> R.string.notice_forbidden
      FailureKind.KUBELET -> R.string.notice_kubelet
      FailureKind.IMPERSONATION -> R.string.notice_impersonation
      FailureKind.ACT_AS_INVALID -> R.string.notice_act_as_invalid
      FailureKind.SERVER -> R.string.notice_server
      FailureKind.OTHER -> R.string.notice_failed
    }

/**
 * This failure as a notice at [scope]: its kind's shape ([FailureKind.toNotice]), its sentence
 * with the next step as the body, and its own words as the detail. A failure of no known kind
 * has no sentence of its own: its words are the body, under [title] when the caller names what
 * failed.
 */
fun ReadFailure.toNotice(scope: Scope = Scope.PAGE, title: Txt? = null, source: Source? = null): Notice {
  val shape = kind.toNotice()
  val other = kind == FailureKind.OTHER
  return shape.copy(
    title = if (other && title != null) title else shape.title,
    body = if (other) said else sentence,
    detail = said.takeIf { !other && it != sentence },
    scope = scope,
    freshness = Freshness.Missing,
    source = source,
    // Beside Retry: the address, which may be wrong too, comes after the VPN.
    fixes = if (vpnOff) shape.fixes.flatMap { if (it == Fix.RETRY) listOf(it, Fix.VPN_SETTINGS) else listOf(it) } else shape.fixes,
  )
}

/** A notice reported by the part of a page at [path] (the page, a tab, a chart). */
data class Report(val path: List<String>, val notice: Notice)

/** Where one notice shows ([at]) and the reports it speaks for ([covered]): those show a quiet placeholder. */
data class Placement(val at: List<String>, val notice: Notice, val covered: List<List<String>>)

/**
 * Deduplication at the narrowest common scope: reports of one problem (one source, and the same
 * notice wherever it shows, whenever each part was last read) are told once at the longest path they share. A report without a
 * source, or alone with its problem, stays where it was reported; so do two failures of one
 * source that differ (a 403 on one list and a timeout on another). A group placed at the page
 * or above it takes the page's scope; deeper, a section's.
 */
fun place(reports: List<Report>): List<Placement> =
  reports
    .withIndex()
    .groupBy { (i, r) -> r.notice.problem ?: i }
    .values
    .map { group ->
      val rs = group.map { it.value }
      if (rs.size == 1) Placement(rs[0].path, rs[0].notice, emptyList())
      else {
        val at = rs.map { it.path }.reduce { a, b -> a.zip(b).takeWhile { (x, y) -> x == y }.map { it.first } }
        val scope = if (at.size <= 1) Scope.PAGE else Scope.SECTION
        // Content read at different times is as old as the oldest of it.
        val oldest = rs.mapNotNull { (it.notice.freshness as? Freshness.Stale)?.since }.minOrNull()
        Placement(at, rs[0].notice.copy(scope = scope, freshness = oldest?.let(Freshness::Stale) ?: rs[0].notice.freshness), rs.map { it.path })
      }
    }

/**
 * What tells one problem from another, for [place]: the notice wherever it shows and whenever its
 * content was last read, from its source; null without one, which is no problem shared.
 */
val Notice.problem: Any?
  get() = source?.let { copy(scope = Scope.SECTION, freshness = if (freshness is Freshness.Stale) STALE else freshness) }

/** Stale content of any age, as one key: parts read a moment apart fail as one problem. */
private val STALE = Freshness.Stale(Instant.EPOCH)
