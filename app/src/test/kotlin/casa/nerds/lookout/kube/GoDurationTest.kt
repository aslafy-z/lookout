package casa.nerds.lookout.kube

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The durations of the objects, as Go writes them. */
class GoDurationTest {
  @Test
  fun durationsAsGoWritesThem() {
    assertEquals(Duration.ofMinutes(90), goDuration("1h30m"))
    assertEquals(Duration.ofMinutes(90), goDuration("1h30m0s"))
    assertEquals(Duration.ofMinutes(90), goDuration("1.5h"))
    assertEquals(Duration.ofMillis(300), goDuration("300ms"))
    assertEquals(Duration.ofHours(720), goDuration("720h"))
    assertEquals(Duration.ofMinutes(-5), goDuration("-5m"))
    assertEquals(Duration.ZERO, goDuration("0"))
    for (other in listOf(null, "", " ", "-", "1 day", "10d", "Never", "1h later")) assertNull(other, goDuration(other))
  }

  @Test
  fun wholeDaysAreSaidAsDays() {
    assertEquals("90 d", durationSaid("2160h"))
    assertEquals("30 d", durationSaid("720h0m0s"))
    assertEquals("1 d", durationSaid("24h"))
    assertEquals("not a whole day", "36h", durationSaid("36h0m0s"))
  }

  @Test
  fun anyOtherIsAsItIsWrittenWithoutTheZerosGoAdds() {
    assertEquals("1h", durationSaid("1h0m0s"))
    assertEquals("5m", durationSaid("5m0s"))
    assertEquals("1h30m", durationSaid("1h30m"))
    assertEquals("1h0m30s", durationSaid("1h0m30s"))
    assertEquals("10m", durationSaid("10m"))
    assertEquals("0s", durationSaid("0s"))
    assertEquals("Prometheus has units of its own", "15d", durationSaid("15d"))
    assertEquals("", durationSaid(""))
  }
}
