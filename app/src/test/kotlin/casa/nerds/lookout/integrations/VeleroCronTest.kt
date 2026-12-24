package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Velero's schedules as robfig/cron reads them: what [CronSchedule] reads, `@every`, and the words and periods the pages show. */
class VeleroCronTest {

  private fun at(s: String) = Instant.parse(s)

  @Test
  fun theNextRunIsTheFirstMinuteOfTheCronAfterTheLastBackup() {
    val daily = VeleroCron.parse("0 2 * * *")!!
    // Velero writes the last backup when it starts it, a few seconds after the minute.
    assertEquals(at("2026-12-09T02:00:00Z"), daily.next(at("2026-12-08T02:00:04Z")))
    assertEquals(at("2026-12-08T02:00:00Z"), daily.next(at("2026-12-08T01:59:59.500Z")))
    assertEquals(at("2026-12-08T02:00:00Z"), VeleroCron.parse("CRON_TZ=Europe/Paris 0 3 * * *")!!.next(at("2026-12-07T12:00:00Z")))
    assertEquals(at("2026-12-13T03:30:00Z"), VeleroCron.parse("30 3 * * sun")!!.next(at("2026-12-08T05:00:00Z")))
  }

  @Test
  fun everyCountsFromTheLastBackup() {
    val hourly = VeleroCron.parse("@every 1h")!!
    assertEquals(Duration.ofHours(1), hourly.every)
    assertEquals(at("2026-12-08T06:16:08Z"), hourly.next(at("2026-12-08T05:16:08.300Z")))
    assertEquals(Duration.ofMinutes(90), VeleroCron.parse("@every 1h30m")!!.every)
    assertEquals(Duration.ofHours(1), VeleroCron.parse("@every 1h0m0s")!!.period(at("2026-12-08T05:00:00Z")))
  }

  @Test
  fun whatVeleroRefusesDoesNotRead() {
    assertNull(VeleroCron.parse("61 * * * *"))
    assertNull(VeleroCron.parse("@every"))
    assertNull(VeleroCron.parse("@every 1d"))
    assertNull(VeleroCron.parse("0 2 * *"))
    assertNull(VeleroCron.parse(""))
  }

  @Test
  fun thePeriodIsTheLongestGapBetweenRuns() {
    val from = at("2026-12-08T05:00:00Z")
    assertEquals(Duration.ofDays(1), VeleroCron.parse("0 2 * * *")!!.period(from))
    assertEquals(Duration.ofDays(7), VeleroCron.parse("@weekly")!!.period(from))
    // Weekdays only: the weekend is the longest gap.
    assertEquals(Duration.ofDays(3), VeleroCron.parse("0 2 * * 1-5")!!.period(from))
    assertEquals(Duration.ofHours(6), VeleroCron.parse("15 */6 * * *")!!.period(from))
  }

  @Test
  fun commonShapesReadInWords() {
    fun words(s: String) = VeleroCron.parse(s)!!.words()?.en()
    assertEquals("Every day at 02:00 UTC", words("0 2 * * *"))
    assertEquals("Every day at 00:00 UTC", words("@daily"))
    assertEquals("Every day at 03:00 Europe/Paris", words("CRON_TZ=Europe/Paris 0 3 * * *"))
    assertEquals("Every Sunday at 03:30 UTC", words("30 3 * * 0"))
    assertEquals("Every Sunday at 03:30 UTC", words("30 3 * * SUN"))
    assertEquals("On day 1 of every month at 04:00 UTC", words("0 4 1 * *"))
    assertEquals("Every hour at :15", words("15 * * * *"))
    assertEquals("Every 6 h at :15", words("15 */6 * * *"))
    assertEquals("Every 10 min", words("*/10 * * * *"))
    assertEquals("Every 1 h", words("@every 1h"))
    assertEquals("Monday to Friday at 02:00 UTC", words("0 2 * * 1-5"))
    assertEquals("Every 1 min", words("* * * * *"))
    assertNull(words("0 2 * * 1,3"))
    // At :00 and :45, not every 45 minutes.
    assertNull(words("*/45 * * * *"))
    assertNull(words("0 2 1 6 *"))
  }

  @Test
  fun aScheduleOfEverySeventhDayIsNotLateTheDayAfter() {
    val from = Instant.parse("2026-12-08T14:00:00Z")
    assertEquals(Duration.ofDays(7), VeleroCron.parse("0 2 */7 * *")!!.period(from))
    assertEquals(Duration.ofDays(1), VeleroCron.parse("0 2 */1 * *")!!.period(from))
  }
}
