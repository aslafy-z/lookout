package casa.nerds.lookout.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsesTest {
  private val hour = 3_600_000L
  private val day = 24 * hour

  private fun openings(vararg at: Long) = at.fold(Uses.NONE) { uses, t -> uses.opened("Deployment", "media", "jellyfin", t) }

  private fun Uses.jellyfin() = of("Deployment", "media", "jellyfin")

  @Test
  fun anObjectCountsFromItsSecondOpening() {
    assertEquals(0.0, openings(day).jellyfin(), 0.0)
    assertTrue(openings(day, 2 * day).jellyfin() > 0)
    assertEquals("another of the name", 0.0, openings(day, 2 * day).of("Service", "media", "jellyfin"), 0.0)
  }

  @Test
  fun aPageOpenedAgainWithinTheHourIsTheSameVisit() {
    assertEquals(0.0, openings(day, day + hour / 2, day + hour - 1).jellyfin(), 0.0)
  }

  @Test
  fun whatIsLeftAloneFades() {
    val used = openings(day, 2 * day, 3 * day)
    assertTrue(Uses(used.all, 10 * day).jellyfin() > 0)
    assertEquals(0.0, Uses(used.all, 60 * day).jellyfin(), 0.0)
  }

  @Test
  fun aNamespaceIsUsedThroughWhatIsOpenedInIt() {
    val uses = Uses.NONE.opened("Pod", "media", "a", day).opened("Pod", "media", "b", day).opened("Pod", "home", "c", day)
    assertTrue(uses.ofNamespace("media") > 0)
    assertEquals(0.0, uses.ofNamespace("home"), 0.0)
  }

  @Test
  fun theLeastUsedGoPastTheMost() {
    var uses = openings(day, 2 * day)
    repeat(300) { uses = uses.opened("Pod", "ns", "p$it", 3 * day) }
    assertEquals(200, uses.all.size)
    assertTrue(uses.jellyfin() > 0)
  }
}
