package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.cronStar
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.regex.PatternSyntaxException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * A schedule of five fields (minute, hour, day of month, month, day of week), read as Argo CD
 * reads a sync window's: robfig/cron's parser with those five fields, names of months and days
 * allowed, no descriptor (`@daily`). Each field holds the values it fires on.
 */
class Cron private constructor(
  private val minutes: Set<Int>,
  private val hours: Set<Int>,
  private val days: Set<Int>,
  private val months: Set<Int>,
  private val weekdays: Set<Int>,
  /** A day matches on both day fields when either leaves every day to the other ([cronStar]), on either of them otherwise. */
  private val anyDay: Boolean,
) {
  /**
   * The first minute strictly after [after] the schedule fires on, in [after]'s zone; null within
   * five years. A day is stepped to by its date and an hour by its instant: where the clocks
   * change, a day may start at 01:00 and an hour may come twice.
   */
  fun next(after: ZonedDateTime): ZonedDateTime? {
    var t = after.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
    val end = after.plusYears(5)
    while (t.isBefore(end)) {
      when {
        t.monthValue !in months -> t = t.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay(t.zone)
        !dayMatches(t) -> t = t.toLocalDate().plusDays(1).atStartOfDay(t.zone)
        t.hour !in hours -> t = t.plusMinutes(60L - t.minute)
        t.minute !in minutes -> t = t.plusMinutes(1)
        else -> return t
      }
    }
    return null
  }

  private fun dayMatches(t: ZonedDateTime): Boolean {
    val dom = t.dayOfMonth in days
    // java.time counts Monday as 1 and Sunday as 7; cron counts Sunday as 0.
    val dow = t.dayOfWeek.value % 7 in weekdays
    return if (anyDay) dom && dow else dom || dow
  }

  companion object {
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").withIndex().associate { it.value to it.index + 1 }
    private val WEEKDAYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat").withIndex().associate { it.value to it.index }

    /** [text] as a schedule, or null when Argo CD would refuse it too. */
    fun parse(text: String): Cron? {
      val fields = text.trim().split(Regex("\\s+"))
      if (fields.size != 5) return null
      val minutes = field(fields[0], 0, 59) ?: return null
      val hours = field(fields[1], 0, 23) ?: return null
      val days = field(fields[2], 1, 31) ?: return null
      val months = field(fields[3], 1, 12, MONTHS) ?: return null
      val weekdays = field(fields[4], 0, 6, WEEKDAYS) ?: return null
      return Cron(minutes, hours, days, months, weekdays, anyDay = cronStar(fields[2]) || cronStar(fields[4]))
    }

    private fun field(text: String, min: Int, max: Int, names: Map<String, Int> = emptyMap()): Set<Int>? {
      val values = mutableSetOf<Int>()
      for (part in text.split(',')) {
        val range = part.substringBefore('/')
        val step = if ('/' in part) part.substringAfter('/').toIntOrNull()?.takeIf { it > 0 } ?: return null else 1
        val value = { s: String -> s.toIntOrNull() ?: names[s.lowercase()] }
        val (from, to) =
          when {
            range == "*" || range == "?" -> min to max
            '-' in range -> (value(range.substringBefore('-')) ?: return null) to (value(range.substringAfter('-')) ?: return null)
            // `5/15` runs from 5 to the end of the range.
            '/' in part -> (value(range) ?: return null) to max
            else -> (value(range) ?: return null).let { it to it }
          }
        if (from < min || to > max || from > to) return null
        values += (from..to step step)
      }
      return values
    }
  }
}

/** A duration as Go writes it (`1h`, `90m`, `1h30m`, `1.5h`), or null when it is not one. */
fun goDuration(text: String): Duration? {
  val t = text.trim()
  if (t.isEmpty()) return null
  if (t == "0") return Duration.ZERO
  val units = mapOf("ns" to 1L, "us" to 1_000L, "µs" to 1_000L, "ms" to 1_000_000L, "s" to 1_000_000_000L, "m" to 60_000_000_000L, "h" to 3_600_000_000_000L)
  val part = Regex("(\\d+(?:\\.\\d*)?|\\.\\d+)(ns|us|µs|ms|s|m|h)")
  val body = t.removePrefix("-").removePrefix("+")
  var nanos = 0.0
  var at = 0
  while (at < body.length) {
    val m = part.matchAt(body, at) ?: return null
    nanos += m.groupValues[1].toDouble() * units.getValue(m.groupValues[2])
    at = m.range.last + 1
  }
  return Duration.ofNanos((if (t.startsWith("-")) -nanos else nanos).toLong())
}

/**
 * Whether [name] matches [pattern] as Argo CD's globs (gobwas) do: `*` stands for any run of
 * characters, `?` for one, `[abc]` and `[a-z]` for one of a class (`[!abc]` for one outside it),
 * `{a,b}` for one of the patterns between the braces. An unclosed `[` or `{` is literal. A
 * pattern that does not compile (`[!]`, `[z-a]`) matches nothing, as in Argo CD.
 */
fun globMatches(pattern: String, name: String): Boolean =
  try {
    Regex(globRegex(pattern)).matches(name)
  } catch (_: PatternSyntaxException) {
    false
  }

private fun globRegex(pattern: String): String =
  buildString {
    var i = 0
    while (i < pattern.length) {
      val c = pattern[i]
      when {
        c == '*' -> append(".*")
        c == '?' -> append('.')
        c == '[' && pattern.indexOf(']', i + 2) > 0 -> {
          val end = pattern.indexOf(']', i + 2)
          val body = pattern.substring(i + 1, end)
          append('[')
          if (body.startsWith('!')) append('^')
          // Only the range dash keeps its meaning inside the class; every other character is literal.
          body.removePrefix("!").forEach { ch -> if (ch == '-' || ch.isLetterOrDigit()) append(ch) else append('\\').append(ch) }
          append(']')
          i = end
        }
        c == '{' && closingBrace(pattern, i) > 0 -> {
          val end = closingBrace(pattern, i)
          append("(?:").append(alternatives(pattern.substring(i + 1, end)).joinToString("|") { globRegex(it) }).append(')')
          i = end
        }
        // Escaped one by one: Android's regex refuses a bare brace.
        c.isLetterOrDigit() -> append(c)
        else -> append('\\').append(c)
      }
      i++
    }
  }

/** Where the `}` that closes the `{` at [open] is, nested braces skipped; -1 when none does. */
private fun closingBrace(pattern: String, open: Int): Int {
  var depth = 0
  for (i in open until pattern.length) {
    when (pattern[i]) {
      '{' -> depth++
      '}' -> if (--depth == 0) return i
    }
  }
  return -1
}

/** The patterns of a `{a,b}` body, split at the commas outside nested braces. */
private fun alternatives(body: String): List<String> {
  val parts = mutableListOf<String>()
  var depth = 0
  var from = 0
  body.forEachIndexed { i, c ->
    when {
      c == '{' -> depth++
      c == '}' -> depth--
      c == ',' && depth == 0 -> {
        parts += body.substring(from, i)
        from = i + 1
      }
    }
  }
  return parts + body.substring(from)
}

/**
 * One sync window of an AppProject: [deny] or allow, from each time [schedule] fires for
 * [duration], in [zone]. It applies to the apps whose name, destination namespace or destination
 * cluster (server or name) matches one of its patterns, or all of the lists it has when [all]
 * (`andOperator`). [manualSync] lets a person sync while it denies. [cron] and [length] are null
 * when Argo CD could not read them either: such a window holds every sync ([SyncWindows.block]).
 */
data class SyncWindow(
  val deny: Boolean,
  val kind: String,
  val schedule: String,
  val duration: String,
  val zone: String?,
  val applications: List<String>,
  val namespaces: List<String>,
  val clusters: List<String>,
  val all: Boolean,
  val manualSync: Boolean,
  val description: String?,
) {
  /** A zone written in front of the schedule, which wins over [zone] and has to exist. */
  private val prefix: MatchResult? = ZONE_PREFIX.find(schedule)
  private val length: Duration? = goDuration(duration)

  /** Argo CD takes a [zone] it does not know for UTC, and says so in its log only. */
  private val zoneId: ZoneId = (prefix?.groupValues?.get(1) ?: zone)?.let(::zoneOf) ?: ZoneOffset.UTC
  private val cron: Cron? = if (prefix != null && zoneOf(prefix.groupValues[1]) == null) null else Cron.parse(prefix?.groupValues?.get(2) ?: schedule)

  /** Whether Argo CD can read the schedule and the duration. */
  val readable: Boolean
    get() = cron != null && length != null

  /**
   * Whether the window is open at [now]: as Argo CD decides it, the schedule fires within the
   * duration before [now].
   */
  fun active(now: Instant): Boolean {
    val start = lastStart(now) ?: return false
    return start.isBefore(now)
  }

  /** When the window that is open at [now] closes; null when none is. */
  fun endsAt(now: Instant): Instant? {
    val start = lastStart(now) ?: return null
    return start.plus(length ?: return null)
  }

  /** When the window next opens after [now]. */
  fun nextStart(now: Instant): Instant? {
    val cron = cron ?: return null
    return cron.next(now.atZone(zoneId))?.toInstant()
  }

  /** The last time the schedule fired within the duration before [now], or null. */
  private fun lastStart(now: Instant): Instant? {
    val cron = cron ?: return null
    val length = length ?: return null
    var start = cron.next(now.minus(length).atZone(zoneId)) ?: return null
    if (!start.toInstant().isBefore(now)) return null
    while (true) {
      val later = cron.next(start) ?: break
      if (!later.toInstant().isBefore(now)) break
      start = later
    }
    return start.toInstant()
  }

  /** Whether the window applies to [app], by its name and its destination. */
  fun matches(app: ArgoApp): Boolean {
    val dest = app.spec.destination
    val byApp = applications.takeIf { it.isNotEmpty() }?.let { p -> p.any { globMatches(it, app.metadata.name) } }
    val byNamespace = namespaces.takeIf { it.isNotEmpty() }?.let { p -> p.any { globMatches(it, dest?.namespace.orEmpty()) } }
    val byCluster = clusters.takeIf { it.isNotEmpty() }?.let { p -> p.any { globMatches(it, dest?.server.orEmpty()) || globMatches(it, dest?.name.orEmpty()) } }
    val said = listOfNotNull(byApp, byNamespace, byCluster)
    if (said.isEmpty()) return false
    return if (all) said.all { it } else said.any { it }
  }

  companion object {
    private val ZONE_PREFIX = Regex("^(?:CRON_TZ|TZ)=(\\S*)\\s+(.*)$")

    /** The zone [name] names in the zone database, the one Argo CD reads; not an offset, which it does not take. */
    private fun zoneOf(name: String): ZoneId? = if (name in ZoneId.getAvailableZoneIds()) try { ZoneId.of(name) } catch (_: DateTimeException) { null } else null

    /** The windows of an AppProject's JSON; one without a kind Argo CD knows is left out. */
    fun of(project: JsonObject): List<SyncWindow> =
      (project.at("spec", "syncWindows") as? JsonArray).orEmpty().mapNotNull { e ->
        val w = e as? JsonObject ?: return@mapNotNull null
        val kind = w.text("kind") ?: return@mapNotNull null
        if (kind != "allow" && kind != "deny") return@mapNotNull null
        SyncWindow(
          deny = kind == "deny",
          kind = kind,
          schedule = w.text("schedule").orEmpty(),
          duration = w.text("duration").orEmpty(),
          zone = w.text("timeZone"),
          applications = w.texts("applications"),
          namespaces = w.texts("namespaces"),
          clusters = w.texts("clusters"),
          all = (w["andOperator"] as? JsonPrimitive)?.booleanOrNull ?: false,
          manualSync = (w["manualSync"] as? JsonPrimitive)?.booleanOrNull ?: false,
          description = w.text("description")?.takeIf { it.isNotBlank() },
        )
      }

    private fun JsonElement.at(vararg keys: String): JsonElement? {
      var current: JsonElement = this
      for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
      return current
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.texts(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
  }
}

/**
 * Why an app cannot be synced now: an open deny window, allow windows all closed, or a window
 * Argo CD cannot read ([unreadable]). [manual] tells whether a person still may.
 */
data class SyncBlock(val byDeny: Boolean, val manual: Boolean, val unreadable: Boolean = false)

object SyncWindows {
  /**
   * Whether the windows of a project keep [app] from syncing at [now], as Argo CD decides it:
   * an open deny window that applies to it blocks every sync, and a manual one too unless each
   * of those windows allows manual syncs; else, when allow windows apply to it and none is open,
   * syncs wait for one, and a person may sync when one of them allows manual syncs. A window
   * that applies to it with a schedule or a duration that does not read holds every sync, until
   * someone mends the project.
   */
  fun block(windows: List<SyncWindow>, app: ArgoApp, now: Instant): SyncBlock? {
    val applying = windows.filter { it.matches(app) }
    if (applying.isEmpty()) return null
    if (applying.any { !it.readable }) return SyncBlock(byDeny = false, manual = false, unreadable = true)
    val open = applying.filter { it.active(now) }
    val denying = open.filter { it.deny }
    if (denying.isNotEmpty()) return SyncBlock(byDeny = true, manual = denying.all { it.manualSync })
    if (open.any { !it.deny }) return null
    val allows = applying.filter { !it.deny }
    if (allows.isEmpty()) return null
    return SyncBlock(byDeny = false, manual = allows.any { it.manualSync })
  }
}
