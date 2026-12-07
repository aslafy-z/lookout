package casa.nerds.lookout.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeOfDayTest {
  @Test
  fun todayIsAClockTimeAnotherDayHasItsWeekday() {
    val today = LocalDate.now(ZoneOffset.UTC).atTime(14, 32).toInstant(ZoneOffset.UTC)
    assertEquals("14:32", timeOfDay(today, ZoneOffset.UTC))
    val other = timeOfDay(Instant.parse("2020-01-07T09:05:00Z"), ZoneOffset.UTC)
    assertTrue(other, other.endsWith(" 09:05") && other.length > 5)
  }
}
