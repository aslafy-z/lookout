package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CronTest {

  private fun at(t: String) = Instant.parse(t)

  @Test
  fun fieldsListsRangesStepsAndNames() {
    val s = Cron.parse("*/15 9-17 * jan,jul mon-fri")!!
    assertTrue(s.fires(at("2026-01-06T09:45:00Z")))
    assertFalse(s.fires(at("2026-01-06T09:50:00Z")))
    assertFalse(s.fires(at("2026-02-03T09:45:00Z")))
    // Saturday.
    assertFalse(s.fires(at("2026-07-04T10:00:00Z")))
    assertTrue(Cron.parse("0 0 * * 7")!!.fires(at("2026-12-06T00:00:00Z")))
  }

  @Test
  fun dayOfMonthAndDayOfWeekAreOrWhenBothAreSet() {
    // The 1st of the month, or any Monday.
    val s = Cron.parse("0 12 1 * mon")!!
    assertTrue(s.fires(at("2026-12-01T12:00:00Z")))
    assertTrue(s.fires(at("2026-12-07T12:00:00Z")))
    assertFalse(s.fires(at("2026-12-08T12:00:00Z")))
  }

  @Test
  fun descriptorsAndWhatDoesNotParse() {
    assertTrue(Cron.parse("@daily")!!.fires(at("2026-12-08T00:00:00Z")))
    assertTrue(Cron.parse("@hourly")!!.fires(at("2026-12-08T13:00:00Z")))
    assertNull(Cron.parse("* * *"))
    assertNull(Cron.parse("61 * * * *"))
    assertNull(Cron.parse("* * * * funday"))
  }

  @Test
  fun aWindowHoldsFromItsFireForItsDuration() {
    val nine = "0 9 * * mon-fri"
    val eight = Duration.ofHours(8)
    assertEquals(true, Cron.within(nine, eight, at("2026-12-08T09:00:00Z")))
    assertEquals(true, Cron.within(nine, eight, at("2026-12-08T16:59:00Z")))
    assertEquals(false, Cron.within(nine, eight, at("2026-12-08T17:00:00Z")))
    assertEquals(false, Cron.within(nine, eight, at("2026-12-08T08:59:00Z")))
    assertNull(Cron.within("nope", eight, at("2026-12-08T09:00:00Z")))
    assertEquals(at("2026-12-09T09:00:00Z"), Cron.next(nine, at("2026-12-08T10:00:00Z")))
  }

  @Test
  fun goDurations() {
    assertEquals(Duration.ofHours(720), Cron.goDuration("720h"))
    assertEquals(Duration.ofMinutes(90), Cron.goDuration("1h30m"))
    assertEquals(Duration.ofMinutes(90), Cron.goDuration("1h30m0s"))
    assertNull(Cron.goDuration("Never"))
    assertNull(Cron.goDuration("10d"))
  }
}
