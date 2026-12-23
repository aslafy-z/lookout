package casa.nerds.lookout.kube

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CronScheduleTest {
  private val hour = Duration.ofHours(1)
  private val week = Duration.ofDays(7)
  private val days = Duration.ofDays(3)

  private fun next(schedule: String, after: String, within: Duration = hour, zone: String? = null) = CronSchedule.parse(schedule, zone)?.next(Instant.parse(after), within)?.toString()

  @Test
  fun theNextRunIsTheFirstMinuteThatMatchesAfterNow() {
    assertEquals("2026-12-08T14:30:00Z", next("30 * * * *", "2026-12-08T14:18:20Z"))
    // A run that starts this very minute has started: the next one is told.
    assertEquals("2026-12-08T15:30:00Z", next("30 * * * *", "2026-12-08T14:30:00Z"))
    assertEquals("2026-12-08T15:18:00Z", next("18 15 * * *", "2026-12-08T14:18:20Z"))
    assertNull(next("19 15 * * *", "2026-12-08T14:18:20Z"))
    assertEquals("2026-12-09T03:00:00Z", next("0 3 * * *", "2026-12-08T14:18:20Z", week))
  }

  @Test
  fun listsRangesStepsAndNamesRead() {
    assertEquals("2026-12-08T14:20:00Z", next("*/5 * * * *", "2026-12-08T14:18:20Z"))
    assertEquals("2026-12-08T14:45:00Z", next("15,45 * * * *", "2026-12-08T14:18:20Z"))
    assertEquals("2026-12-08T18:15:00Z", next("15 */6 * * *", "2026-12-08T14:18:20Z", week))
    assertEquals("2026-12-08T14:40:00Z", next("10-50/15 * * * *", "2026-12-08T14:30:00Z"))
    assertEquals("2026-12-08T14:50:00Z", next("20/15 14 * * *", "2026-12-08T14:36:00Z"))
    // 2026-12-08 is a Tuesday.
    assertEquals("2026-12-11T08:00:00Z", next("0 8 * * FRI", "2026-12-08T14:18:20Z", week))
    assertEquals("2026-12-13T08:00:00Z", next("0 8 * * 7", "2026-12-08T14:18:20Z", week))
    // A step from a weekday ends on Saturday: Monday, Wednesday and Friday.
    assertEquals("2026-12-28T02:00:00Z", next("0 2 * * 1/2", "2026-12-26T12:00:00Z", week))
    assertEquals("2026-12-14T08:00:00Z", next("0 8 * * mon-fri", "2026-12-11T14:00:00Z", week))
    assertEquals("2027-01-01T00:00:00Z", next("0 0 1 JAN *", "2026-12-08T14:18:20Z", Duration.ofDays(40)))
    assertEquals("2026-12-08T15:00:00Z", next("0 * ? * *", "2026-12-08T14:18:20Z"))
  }

  @Test
  fun aDayMatchesOnEitherFieldWhenBothAreSet() {
    // The 13th or a Friday: Friday the 11th comes first.
    assertEquals("2026-12-11T00:00:00Z", next("0 0 13 * 5", "2026-12-08T14:18:20Z", week))
    assertEquals("2026-12-13T00:00:00Z", next("0 0 13 * 5", "2026-12-11T00:00:00Z", week))
    // A step over every day still leaves the other field alone to decide.
    assertEquals("2026-12-11T00:00:00Z", next("0 0 */1 * 5", "2026-12-08T14:18:20Z", week))
  }

  @Test
  fun aStepNarrowsADayField() {
    fun runs(schedule: String, from: String, count: Int) = generateSequence(Instant.parse(from)) { CronSchedule.parse(schedule)!!.next(it, Duration.ofDays(32)) }.drop(1).take(count).map { it.toString().take(10) }.toList()
    // Every other day of the month starts again on the 1st, as cron counts it.
    assertEquals(listOf("2026-12-29", "2026-12-31", "2027-01-01", "2027-01-03"), runs("0 3 */2 * *", "2026-12-28T00:00:00Z", 4))
    assertEquals(listOf("2026-12-15", "2026-12-22", "2026-12-29", "2027-01-01"), runs("0 2 */7 * *", "2026-12-08T14:00:00Z", 4))
    // Sunday, Tuesday, Thursday, Saturday.
    assertEquals(listOf("2026-12-10", "2026-12-12", "2026-12-13", "2026-12-15"), runs("0 2 * * */2", "2026-12-08T14:00:00Z", 4))
    // Both fields narrow the day: either is enough. 2026-12-14 is a Monday.
    assertEquals(listOf("2026-12-09", "2026-12-11", "2026-12-13", "2026-12-14"), runs("0 0 */2 * 1", "2026-12-08T14:00:00Z", 4))
  }

  @Test
  fun macrosRead() {
    assertEquals("2026-12-08T15:00:00Z", next("@hourly", "2026-12-08T14:18:20Z"))
    assertEquals("2026-12-09T00:00:00Z", next("@daily", "2026-12-08T14:18:20Z", week))
    assertEquals("2026-12-09T00:00:00Z", next("@midnight", "2026-12-08T14:18:20Z", week))
    assertEquals("2026-12-13T00:00:00Z", next("@weekly", "2026-12-08T14:18:20Z", week))
    assertEquals("2027-01-01T00:00:00Z", next("@monthly", "2026-12-08T14:18:20Z", Duration.ofDays(40)))
    assertEquals("2027-01-01T00:00:00Z", next("@yearly", "2026-12-08T14:18:20Z", Duration.ofDays(40)))
    assertEquals("2027-01-01T00:00:00Z", next("@annually", "2026-12-08T14:18:20Z", Duration.ofDays(40)))
  }

  @Test
  fun aScheduleRunsInItsTimeZone() {
    // 03:00 in Paris is 02:00 UTC in winter and 01:00 UTC in summer.
    assertEquals("2026-12-09T02:00:00Z", next("0 3 * * *", "2026-12-08T14:18:20Z", week, zone = "Europe/Paris"))
    assertEquals("2026-07-02T01:00:00Z", next("0 3 * * *", "2026-07-01T14:18:20Z", week, zone = "Europe/Paris"))
    assertEquals("2026-12-08T20:00:00Z", next("TZ=America/New_York 0 15 * * *", "2026-12-08T14:18:20Z", week))
    assertEquals("2026-12-09T06:00:00Z", next("CRON_TZ=Asia/Tokyo 0 15 * * *", "2026-12-08T14:18:20Z", week))
    // spec.timeZone comes before a prefix.
    assertEquals("2026-12-08T15:00:00Z", next("TZ=Asia/Tokyo 0 15 * * *", "2026-12-08T14:18:20Z", week, zone = "Etc/UTC"))
    // A zone of half an hour moves the minute too.
    assertEquals("2026-12-08T14:30:00Z", next("0 * * * *", "2026-12-08T14:18:20Z", zone = "Asia/Kolkata"))
  }

  @Test
  fun aTimeTheClocksSkipDoesNotRunAndOneTheyRepeatIsFoundOnce() {
    // Paris moves from 02:00 to 03:00 on 2026-03-29: 02:30 is not a time of that day.
    assertEquals("2026-03-30T00:30:00Z", next("30 2 * * *", "2026-03-28T12:00:00Z", week, zone = "Europe/Paris"))
    assertEquals("2026-03-29T01:30:00Z", next("30 3 * * *", "2026-03-28T12:00:00Z", week, zone = "Europe/Paris"))
    // It moves back from 03:00 to 02:00 on 2026-10-25: 02:30 comes twice, the first at 00:30 UTC.
    assertEquals("2026-10-25T00:30:00Z", next("30 2 * * *", "2026-10-24T12:00:00Z", week, zone = "Europe/Paris"))
  }

  /** Each run found is the first minute, walked one by one over a change of clocks, that shows the time asked. */
  @Test
  fun noRunIsMissedWhereTheClocksChange() {
    fun walked(from: Instant, zone: String, shows: (ZonedDateTime) -> Boolean) = generateSequence(from.plusSeconds(60)) { it.plusSeconds(60) }.takeWhile { it <= from.plus(days) }.firstOrNull { shows(it.atZone(ZoneId.of(zone))) }
    val changes = listOf("Europe/Paris" to "2026-03-28", "Europe/Paris" to "2026-10-24", "Australia/Lord_Howe" to "2026-04-03", "Australia/Lord_Howe" to "2026-10-02", "Asia/Beirut" to "2026-03-28", "Atlantic/Azores" to "2026-10-24", "America/Havana" to "2026-10-31")
    for ((zone, day) in changes) for (hour in 0..3) for (half in 0..71 step 5) {
      val from = Instant.parse("${day}T00:00:00Z").plusSeconds(half * 1800L)
      assertEquals("$hour:15 $zone after $from", walked(from, zone) { it.hour == hour && it.minute == 15 }, CronSchedule.parse("15 $hour * * *", zone)!!.next(from, days))
      assertEquals("Sunday $hour:45 $zone after $from", walked(from, zone) { it.dayOfWeek == DayOfWeek.SUNDAY && it.hour == hour && it.minute == 45 }, CronSchedule.parse("45 $hour * * 0", zone)!!.next(from, days))
    }
  }

  @Test
  fun whatDoesNotReadHasNoRun() {
    for (schedule in listOf("", "* * * *", "* * * * * *", "60 * * * *", "* 24 * * *", "0 0 0 * *", "0 0 * 13 *", "0 0 * * 8", "a * * * *", "*/0 * * * *", "5-1 * * * *", "@every 1h", "@reboot", "1,,2 * * * *", "* * * * funday")) {
      assertNull(schedule, CronSchedule.parse(schedule))
    }
    assertNull(CronSchedule.parse("0 * * * *", "Mars/Olympus"))
    assertNull(CronSchedule.parse("TZ=Nowhere/Land 0 * * * *"))
    assertNotNull(CronSchedule.parse("  0   *  * * *  "))
  }

  @Test
  fun aWindowHoldsFromARunForItsLength() {
    val budget = CronSchedule.parse("0 9 * * mon-fri", "UTC")!!
    val eight = Duration.ofHours(8)
    // 2026-12-08 is a Tuesday: the window runs from 09:00 to 17:00, its end not in it.
    assertEquals(true, budget.opened(Instant.parse("2026-12-08T09:00:00Z"), eight))
    assertEquals(true, budget.opened(Instant.parse("2026-12-08T16:59:59Z"), eight))
    assertEquals(false, budget.opened(Instant.parse("2026-12-08T17:00:00Z"), eight))
    assertEquals(false, budget.opened(Instant.parse("2026-12-08T08:59:00Z"), eight))
    // Saturday: no run opened one.
    assertEquals(false, budget.opened(Instant.parse("2026-12-12T10:00:00Z"), eight))
    // A window longer than a day still holds from Friday's run into Saturday.
    assertEquals(true, budget.opened(Instant.parse("2026-12-12T08:00:00Z"), Duration.ofHours(24)))
  }

  private fun cronJob(name: String, schedule: String, extra: String = "") = Json.parseToJsonElement("""{"metadata":{"namespace":"media","name":"$name"},"spec":{"schedule":"$schedule"$extra}}""") as JsonObject

  @Test
  fun theCronJobsThatRunWithinTheHourAreToldTheSoonestFirst() {
    val now = Instant.parse("2026-12-08T14:18:20Z")
    val runs =
      CronRuns.ahead(
        listOf(
          cronJob("later", "10 15 * * *"),
          cronJob("soon", "30 * * * *"),
          cronJob("tomorrow", "0 3 * * *"),
          cronJob("paused", "30 * * * *", ""","suspend":true"""),
          cronJob("running", "25 * * * *", ""","suspend":false"""),
          cronJob("broken", "every day"),
          cronJob("paris", "45 15 * * *", ""","timeZone":"Europe/Paris""""),
        ),
        now,
      )
    assertEquals(listOf("running" to "2026-12-08T14:25:00Z", "soon" to "2026-12-08T14:30:00Z", "paris" to "2026-12-08T14:45:00Z", "later" to "2026-12-08T15:10:00Z"), runs.map { it.name to it.at.toString() })
    assertEquals(ComingUp.Run("CronJob", "media", "soon", Instant.parse("2026-12-08T14:30:00Z")), runs[1])
  }
}
