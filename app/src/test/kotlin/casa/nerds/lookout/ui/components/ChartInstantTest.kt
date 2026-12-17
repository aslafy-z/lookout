package casa.nerds.lookout.ui.components

import casa.nerds.lookout.text.en
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartInstantTest {
  private val now = Instant.parse("2026-12-17T15:00:00Z")

  private fun read(at: String, from: String, to: String) =
    chartInstant(Instant.parse(at), Instant.parse(from), Instant.parse(to), now, ZoneOffset.UTC, Locale.ENGLISH).en()

  @Test
  fun aChartWithinOneDayReadsTheTimeOfDay() {
    assertEquals("14:32", read("2026-12-16T14:32:00Z", "2026-12-16T13:00:00Z", "2026-12-16T15:00:00Z"))
  }

  @Test
  fun aChartOverSeveralDaysNamesTheDayAsTheAppDoes() {
    val week = arrayOf("2026-12-10T15:00:00Z", "2026-12-17T15:00:00Z")
    assertEquals("14:32", read("2026-12-17T14:32:00Z", week[0], week[1]))
    assertEquals("yesterday 14:32", read("2026-12-16T14:32:00Z", week[0], week[1]))
    assertEquals("Sat 14:32", read("2026-12-12T14:32:00Z", week[0], week[1]))
    assertEquals("10 Dec 15:30", read("2026-12-10T15:30:00Z", week[0], week[1]))
  }

  @Test
  fun aChartAcrossMidnightNamesTheDay() {
    assertEquals("yesterday 23:30", read("2026-12-16T23:30:00Z", "2026-12-16T12:00:00Z", "2026-12-17T00:30:00Z"))
  }
}
