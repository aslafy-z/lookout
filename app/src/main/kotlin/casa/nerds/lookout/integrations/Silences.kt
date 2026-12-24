package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Expressions
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.kube.GoneWays
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Sent
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonPrimitive

/** A change asked of an Alertmanager, described so the confirmation sheet can show it. */
sealed interface AlertWrite {
  /**
   * A new silence from [startsAt] to [endsAt]; Alertmanager starts it at once when [startsAt] is past.
   * With the [id] of one that is not over, that silence with another end: Alertmanager keeps it
   * while its matchers and its start stay the same. [by] is its author, the person signed in when null.
   */
  data class Silence(val matchers: List<AmMatcher>, val startsAt: Instant, val endsAt: Instant, val comment: String, val id: String? = null, val by: String? = null) : AlertWrite

  /** Ends the silence [id] now. */
  data class Expire(val id: String) : AlertWrite
}

/** Where a silence stands: holding alerts back, not started yet, or over. */
enum class SilenceState {
  ACTIVE,
  PENDING,
  EXPIRED,
}

/**
 * What a silence of an alert about a pod may hold back: that pod ([one]), or [every] pod of its
 * [workload], the next ones included. [renamed] when the pod that replaces it has another name.
 */
data class PodScope(val one: AmMatcher, val every: AmMatcher, val workload: String, val renamed: Boolean)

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

  /** The labels of one life of a pod: another value once it is replaced, or its container is. */
  private val PASSING = setOf("uid", "container_id", "pod_ip")
  private const val EXPORTED = "exported_"

  /** An `instance` that is where a scrape reached a pod: an IP and a port. */
  private val SCRAPED = Regex("""(\d{1,3}(\.\d{1,3}){3}|\[[0-9a-fA-F:.]+\]):\d+""")

  /** The labels an `instance` may take the name of, for what was scraped. */
  private val SCRAPED_BY_NAME = listOf("node", "pod", "exported_pod")

  /** The workloads whose pods are replaced under another name. */
  private val RENAMING = setOf("Deployment", "ReplicaSet", "DaemonSet", "Job", "CronJob")

  /**
   * The labels of [alert] a silence holds on to: those that stay when its pod is replaced under
   * the same name, or the exporter that measured it is. An `instance` stays when it is what the
   * alert is about, and when it names something else than the pod or the node scraped: the site
   * an exporter probes.
   */
  fun lasting(alert: AmAlert): Map<String, String> {
    val label = alert.targetLabel
    val instance = alert.labels["instance"].orEmpty()
    val scraped = SCRAPED.matches(instance) || instance.substringBeforeLast(':') in SCRAPED_BY_NAME.map { alert.labels[it] }
    val aboutAddress = label == null || label == "instance" || alert.machine != null || !scraped
    val exporters = "exported_pod" in alert.labels || alert.measured && (label != "pod" || alert.machine != null)
    return alert.labels.filterKeys { name ->
      when (val plain = name.removePrefix(EXPORTED)) {
        in PASSING -> false
        "instance" -> aboutAddress
        "pod" -> plain != name || !exporters
        "node" -> label != "pod" || alert.machine != null
        else -> true
      }
    }
  }

  /** What a silence of all of [alerts] starts from: the [lasting] labels they share. */
  fun start(alerts: List<AmAlert>): List<AmMatcher> = matchersOf(commonLabels(alerts.map { it.copy(labels = lasting(it)) }))

  /**
   * The choice between the pod [alert] is about and every pod of its workload, as [pods] tell it;
   * null when it is about no pod, about one without a workload, or when no expression tells the
   * pods of the workload from the others of the namespace.
   */
  fun podScope(alert: AmAlert, pods: List<KubePod>): PodScope? {
    if (alert.targetLabel != "pod" || alert.machine != null) return null
    val name = alert.subject("pod") ?: return null
    val namespace = alert.targetNamespace ?: return null
    val held = pods.firstOrNull { it.metadata.namespace == namespace && it.metadata.name == name }
    val workload = (if (held != null) held.workload else GoneWays.workload(namespace, name, pods))?.takeIf { LogQueries.namesPods(it.kind) } ?: return null
    val label = if ("exported_pod" in alert.labels) "exported_pod" else "pod"
    val every = AmMatcher(label, LogQueries.podPattern(workload.kind, workload.name), isRegex = true)
    if (matches(every, alert.labels) != true) return null
    // `web-db-x2x9z` of a DaemonSet `web-db` reads like a pod of a Deployment `web`.
    if (pods.any { it.metadata.namespace == namespace && it.workload != workload && matches(every, mapOf(label to it.metadata.name)) != false }) return null
    return PodScope(AmMatcher(label, name), every, workload.name, renamed = workload.kind in RENAMING)
  }

  /** [matchers] with [matcher] in place of those of the same label, or last when there is none. */
  fun with(matchers: List<AmMatcher>, matcher: AmMatcher): List<AmMatcher> {
    val at = matchers.indexOfFirst { it.name == matcher.name }
    return if (at < 0) matchers + matcher else matchers.take(at) + matcher + matchers.drop(at).filter { it.name != matcher.name }
  }

  /** When the first of [alerts] rings again, unless it is over by then: the end of the last of [silences] that holds it back. Null when they do not tell. */
  fun ringsAgain(alerts: List<AmAlert>, silences: List<AmSilence>): Instant? {
    val ends = silences.associate { it.id to instant(it.endsAt) }
    return alerts.mapNotNull { a -> a.status.silencedBy.mapNotNull { ends[it] }.maxOrNull() }.minOrNull()
  }

  /** [silence] with its end [more] later; null when Alertmanager gives no time to start from. */
  fun longer(silence: AmSilence, more: Duration): AlertWrite.Silence? {
    val starts = instant(silence.startsAt) ?: return null
    val ends = instant(silence.endsAt) ?: return null
    return AlertWrite.Silence(silence.matchers, starts, ends + more, silence.comment, silence.id, silence.createdBy.ifBlank { null })
  }

  /** One equality matcher per label, `alertname` first, the others by name: the silence of exactly these labels. */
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
   * not a regular expression.
   */
  fun matches(m: AmMatcher, labels: Map<String, String>): Boolean? {
    val value = labels[m.name].orEmpty()
    val hit = if (m.isRegex) (Expressions.of(m.value) ?: return null).matches(value) else m.value == value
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
   * reads on a phone. Every field of a matcher is written, the API requires them all. A new
   * silence is by [user], the name the cluster knows the person by, through Lookout.
   */
  fun body(silence: AlertWrite.Silence, user: String? = null): String {
    val matchers = silence.matchers.joinToString(",\n") { m -> "    {\"name\": ${JsonPrimitive(m.name)}, \"value\": ${JsonPrimitive(m.value)}, \"isRegex\": ${m.isRegex}, \"isEqual\": ${m.isEqual}}" }
    val author = silence.by ?: user?.let { "$it ($CREATED_BY)" } ?: CREATED_BY
    val id = silence.id?.let { "  \"id\": ${JsonPrimitive(it)},\n" }.orEmpty()
    val fields = listOf("startsAt" to silence.startsAt.toString(), "endsAt" to silence.endsAt.toString(), "createdBy" to author, "comment" to silence.comment.trim())
    return "{\n$id  \"matchers\": [\n$matchers\n  ],\n" + fields.joinToString(",\n") { (name, value) -> "  \"$name\": ${JsonPrimitive(value)}" } + "\n}"
  }

  /** The request [write] is, to the Alertmanager [am] through the API server's service proxy, asked by [user]. */
  fun request(am: Integration, write: AlertWrite, user: String? = null): Sent {
    val service = am.service ?: refuse(txt(R.string.silence_no_service))
    return when (write) {
      is AlertWrite.Silence -> {
        if (write.id != null) checkId(write.id)
        Sent("POST", service.proxyPath(am.pathPrefix + "/api/v2/silences"), body(write, user))
      }
      is AlertWrite.Expire -> {
        checkId(write.id)
        Sent("DELETE", service.proxyPath(am.pathPrefix + "/api/v2/silence/${write.id}"), null)
      }
    }
  }

  private fun checkId(id: String) = checkTxt(ID.matches(id)) { txt(R.string.silence_bad_id, id) }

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
