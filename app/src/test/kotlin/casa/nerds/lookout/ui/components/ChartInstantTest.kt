package casa.nerds.lookout.ui.components

import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartInstantTest {
  private val at = Instant.parse("2026-12-16T14:32:00Z")

  @Test
  fun aChartWithinOneDayReadsTheTimeOfDay() {
    assertEquals("14:32", chartInstant(at, Instant.parse("2026-12-16T13:00:00Z"), Instant.parse("2026-12-16T15:00:00Z"), ZoneOffset.UTC, Locale.ENGLISH))
  }

  @Test
  fun aChartOverSeveralDaysReadsTheDayToo() {
    assertEquals("Wed 16 Dec 14:32", chartInstant(at, Instant.parse("2026-12-10T15:00:00Z"), Instant.parse("2026-12-17T15:00:00Z"), ZoneOffset.UTC, Locale.ENGLISH))
  }

  @Test
  fun aChartAcrossMidnightReadsTheDay() {
    assertEquals("Wed 16 Dec 14:32", chartInstant(at, Instant.parse("2026-12-16T12:00:00Z"), Instant.parse("2026-12-17T00:30:00Z"), ZoneOffset.UTC, Locale.ENGLISH))
  }
}
