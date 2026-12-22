package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.kube.Sent
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonPrimitive

/** A change asked of an Alertmanager, described so the confirmation sheet can show it. */
sealed interface AlertWrite {
  /** A new silence from [startsAt] to [endsAt]; Alertmanager starts it at once when [startsAt] is past. */
  data class Silence(val matchers: List<AmMatcher>, val startsAt: Instant, val endsAt: Instant, val comment: String) : AlertWrite

  /** Ends the silence [id] now. */
  data class Expire(val id: String) : AlertWrite
}

/** Where a silence stands: holding alerts back, not started yet, or over. */
enum class SilenceState {
  ACTIVE,
  PENDING,
  EXPIRED,
}

/** Why a silence cannot be sent as it stands. */
enum class SilenceProblem {
  NO_MATCHER,

  /** A value that is not a regular expression. */
  BAD_REGEX,

  /** Every matcher matches an absent label, which Alertmanager refuses: it would silence everything. */
  MATCHES_EMPTY,
  BAD_DURATION,
  NO_COMMENT,
}

/**
 * Silences as the Alertmanager API v2 takes them (vmalertmanager serves the same API). Built
 * here, apart from the sending, so they can be read and tested.
 */
object Silences {

  const val CREATED_BY = "lookout"

  /** One equality matcher per label, `alertname` first, the others by name: the silence of exactly that alert. */
  fun matchersOf(labels: Map<String, String>): List<AmMatcher> =
    labels.entries.sortedWith(compareBy<Map.Entry<String, String>> { it.key != "alertname" }.thenBy { it.key }).map { AmMatcher(it.key, it.value) }

  /** The labels every one of [alerts] carries with the same value: what a silence of the group starts from. */
  fun commonLabels(alerts: List<AmAlert>): Map<String, String> {
    val first = alerts.firstOrNull()?.labels ?: return emptyMap()
    return first.filter { (name, value) -> alerts.all { it.labels[name] == value } }
  }

  /** [value] as a regular expression that matches it alone, escaped as Go's `regexp.QuoteMeta` does. */
  fun escape(value: String): String = buildString {
    value.forEach { c ->
      if (c in META) append('\\')
      append(c)
    }
  }

  /**
   * [m] switched between equality and regular expression, matching the same alerts: the value
   * is escaped on the way to a regular expression, and unescaped on the way back when it is
   * nothing but an escaped text.
   */
  fun toggleRegex(m: AmMatcher): AmMatcher =
    if (!m.isRegex) {
      m.copy(isRegex = true, value = escape(m.value))
    } else {
      val plain = UNESCAPE.replace(m.value) { Regex.escapeReplacement(it.groupValues[1]) }
      m.copy(isRegex = false, value = if (escape(plain) == m.value) plain else m.value)
    }

  /**
   * Whether [m] matches an alert with [labels], as Alertmanager decides it: an absent label is
   * an empty value, and a regular expression must match the whole value. Null when the value is
   * not a regular expression. Alertmanager reads RE2 and this reads Java's syntax; label values
   * rarely need what the two read differently.
   */
  fun matches(m: AmMatcher, labels: Map<String, String>): Boolean? {
    val value = labels[m.name].orEmpty()
    val hit = if (m.isRegex) (runCatching { Regex(m.value) }.getOrNull() ?: return null).matches(value) else m.value == value
    return hit == m.isEqual
  }

  /**
   * The state Alertmanager gives [silence]; when it gives none, the one its start and end
   * make at [now].
   */
  fun stateOf(silence: AmSilence, now: Instant): SilenceState =
    when (silence.status.state.lowercase()) {
      "active" -> SilenceState.ACTIVE
      "pending" -> SilenceState.PENDING
      "expired" -> SilenceState.EXPIRED
      else -> {
        val starts = instant(silence.startsAt)
        val ends = instant(silence.endsAt)
        when {
          ends != null && !ends.isAfter(now) -> SilenceState.EXPIRED
          starts != null && starts.isAfter(now) -> SilenceState.PENDING
          else -> SilenceState.ACTIVE
        }
      }
    }

  /**
   * The alerts of [alerts] that [silence] covers at [now]. For an active silence, those
   * Alertmanager says it holds back. For a pending one, those its matchers match, counted here:
   * the ones it would hold back if it started now. An expired silence covers none.
   */
  fun covered(silence: AmSilence, alerts: List<AmAlert>, now: Instant): List<AmAlert> =
    when (stateOf(silence, now)) {
      SilenceState.ACTIVE -> alerts.filter { silence.id in it.status.silencedBy }
      SilenceState.PENDING -> if (silence.matchers.isEmpty()) emptyList() else alerts.filter { a -> silence.matchers.all { matches(it, a.labels) == true } }
      SilenceState.EXPIRED -> emptyList()
    }

  /**
   * The silences of [silences] in [state], in the order that matters for it: the active ones
   * that end first, the pending ones that start first, the expired ones that ended last. Of the
   * expired ones, only those that ended within [recent] before [now], unless it is null.
   */
  fun listed(silences: List<AmSilence>, state: SilenceState, now: Instant, recent: Duration? = RECENT): List<AmSilence> {
    val inState = silences.filter { stateOf(it, now) == state }
    return when (state) {
      SilenceState.ACTIVE -> inState.sortedWith(compareBy<AmSilence> { instant(it.endsAt) ?: Instant.MAX }.thenBy { it.id })
      SilenceState.PENDING -> inState.sortedWith(compareBy<AmSilence> { instant(it.startsAt) ?: Instant.MAX }.thenBy { it.id })
      SilenceState.EXPIRED ->
        inState
          .filter { s -> recent == null || (instant(s.endsAt) ?: Instant.MIN).isAfter(now.minus(recent)) }
          .sortedWith(compareByDescending<AmSilence> { instant(it.endsAt) ?: Instant.MIN }.thenBy { it.id })
    }
  }

  /** A time as Alertmanager writes it, null when it is absent or not one. */
  fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** How long an expired silence stays listed before it goes behind "show older". */
  val RECENT: Duration = Duration.ofHours(24)

  /** How many of [alerts] every one of [matchers] matches; null when a matcher cannot be read. */
  fun coverage(matchers: List<AmMatcher>, alerts: List<AmAlert>): Int? {
    if (matchers.any { matches(it, emptyMap()) == null }) return null
    return alerts.count { a -> matchers.all { matches(it, a.labels) == true } }
  }

  /** What keeps a silence of [matchers] for [duration] with [comment] from being sent, the first of them. */
  fun problem(matchers: List<AmMatcher>, duration: Duration?, comment: String): SilenceProblem? {
    val onNoLabel = matchers.map { matches(it, emptyMap()) }
    return when {
      matchers.isEmpty() -> SilenceProblem.NO_MATCHER
      onNoLabel.any { it == null } -> SilenceProblem.BAD_REGEX
      onNoLabel.all { it == true } -> SilenceProblem.MATCHES_EMPTY
      duration == null || duration <= Duration.ZERO -> SilenceProblem.BAD_DURATION
      comment.isBlank() -> SilenceProblem.NO_COMMENT
      else -> null
    }
  }

  /** A duration typed as Alertmanager writes them: `90m`, `2h30m`, `3d`, `1w`. Null when it is not one. */
  fun parseDuration(text: String): Duration? {
    val t = text.lowercase().filterNot { it.isWhitespace() }
    if (!DURATION.matches(t)) return null
    var total = Duration.ZERO
    for (part in PART.findAll(t)) {
      val n = part.groupValues[1].toLongOrNull()?.takeIf { it <= MAX.toMinutes() } ?: return null
      total += Duration.ofMinutes(n * UNIT_MINUTES.getValue(part.groupValues[2]))
    }
    return total.takeIf { it > Duration.ZERO && it <= MAX }
  }

  /**
   * The body of `POST /api/v2/silences`, as it is shown and sent: a matcher per line, so it
   * reads on a phone. Every field of a matcher is written, the API requires them all.
   */
  fun body(silence: AlertWrite.Silence): String {
    val matchers = silence.matchers.joinToString(",\n") { m -> "    {\"name\": ${JsonPrimitive(m.name)}, \"value\": ${JsonPrimitive(m.value)}, \"isRegex\": ${m.isRegex}, \"isEqual\": ${m.isEqual}}" }
    val fields = listOf("startsAt" to silence.startsAt.toString(), "endsAt" to silence.endsAt.toString(), "createdBy" to CREATED_BY, "comment" to silence.comment.trim())
    return "{\n  \"matchers\": [\n$matchers\n  ],\n" + fields.joinToString(",\n") { (name, value) -> "  \"$name\": ${JsonPrimitive(value)}" } + "\n}"
  }

  /** The request [write] is, to the Alertmanager [am] through the API server's service proxy. */
  fun request(am: Integration, write: AlertWrite): Sent {
    val service = am.service ?: refuse(txt(R.string.silence_no_service))
    return when (write) {
      is AlertWrite.Silence -> Sent("POST", service.proxyPath(am.pathPrefix + "/api/v2/silences"), body(write))
      is AlertWrite.Expire -> {
        checkTxt(ID.matches(write.id)) { txt(R.string.silence_bad_id, write.id) }
        Sent("DELETE", service.proxyPath(am.pathPrefix + "/api/v2/silence/${write.id}"), null)
      }
    }
  }

  private const val META = "\\.+*?()|[]{}^$"
  private val UNESCAPE = Regex("""\\([\\.+*?()|\[\]{}^$])""")
  private val DURATION = Regex("""(\d+[mhdw])+""")
  private val PART = Regex("""(\d+)([mhdw])""")
  private val UNIT_MINUTES = mapOf("m" to 1L, "h" to 60L, "d" to 24 * 60L, "w" to 7 * 24 * 60L)

  /** A year: longer is a typo. */
  private val MAX: Duration = Duration.ofDays(366)

  /** Silence ids are UUIDs; nothing else may end up in a path. */
  private val ID = Regex("""[0-9a-fA-F-]{1,64}""")
}
