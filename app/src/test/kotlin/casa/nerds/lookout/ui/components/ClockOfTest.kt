package casa.nerds.lookout.ui.components

import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.en
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockOfTest {
  private val now = Instant.parse("2026-12-09T14:14:00Z")

  private fun clock(at: String) = clockOf(Instant.parse(at), now, ZoneOffset.UTC, Locale.ENGLISH).en()

  @Test
  fun theClockNamesItsDayOnceItIsNotToday() {
    assertEquals("14:02", clock("2026-12-09T14:02:00Z"))
    assertEquals("00:00", clock("2026-12-09T00:00:00Z"))
    assertEquals("yesterday 23:59", clock("2026-12-08T23:59:00Z"))
    assertEquals("Mon 14:02", clock("2026-12-07T14:02:00Z"))
    // Six days back is the last that a weekday names without doubt: a week back is the same weekday as today.
    assertEquals("Thu 09:00", clock("2026-12-03T09:00:00Z"))
    assertEquals("2 Dec 09:00", clock("2026-12-02T09:00:00Z"))
    assertEquals("1 Jan 00:05", clock("2026-01-01T00:05:00Z"))
  }

  @Test
  fun aYearAgoOrMoreNamesTheYear() {
    assertEquals("31 Dec 2025", clock("2025-12-31T23:00:00Z"))
    assertEquals("9 Dec 2025", clock("2025-12-09T14:14:00Z"))
  }

  @Test
  fun aTimeAheadOfNowIsToldByItsDate() {
    assertEquals("10 Dec 09:00", clock("2026-12-10T09:00:00Z"))
  }

  @Test
  fun theAgeIsInItsLargestUnit() {
    assertEquals("just now", ageOf(now.minusSeconds(30), now).en())
    assertEquals("12 min ago", ageOf(now.minusSeconds(12 * 60), now).en())
    assertEquals("3 h ago", ageOf(now.minusSeconds(3 * 3600), now).en())
    assertEquals("400 d ago", ageOf(now.minusSeconds(400 * 86_400L), now).en())
  }

  @Test
  fun theDayIsNamedAcrossTheNewYear() {
    val january = Instant.parse("2027-01-02T08:00:00Z")
    fun clock(at: String) = clockOf(Instant.parse(at), january, ZoneOffset.UTC, Locale.ENGLISH).en()
    assertEquals("yesterday 22:00", clock("2027-01-01T22:00:00Z"))
    assertEquals("Wed 22:00", clock("2026-12-30T22:00:00Z"))
    assertEquals("26 Dec 2026", clock("2026-12-26T22:00:00Z"))
  }
}
