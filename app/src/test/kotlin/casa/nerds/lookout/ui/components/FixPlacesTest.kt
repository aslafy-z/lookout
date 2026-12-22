package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.Fix
import org.junit.Assert.assertEquals
import org.junit.Test

class FixPlacesTest {
  private val three = listOf(Fix.RETRY, Fix.CLUSTER_SETTINGS, Fix.SEE_ACCESS)

  @Test
  fun noFixPlacesNothing() {
    for (details in listOf(true, false)) assertEquals(FixPlaces(emptyList(), emptyList(), emptyList()), fixPlaces(emptyList(), details))
  }

  @Test
  fun oneFixIsOnTheRowAndOnTheFoldedStrip() {
    for (details in listOf(true, false)) assertEquals(FixPlaces(listOf(Fix.RETRY), listOf(Fix.RETRY), emptyList()), fixPlaces(listOf(Fix.RETRY), details))
  }

  @Test
  fun aFailedReadShowsClusterSettingsWithoutOpeningTheDetails() {
    // REFUSED and NO_NAME: Retry and Cluster settings, the server's words as details.
    val places = fixPlaces(three.take(2), details = true)
    assertEquals(listOf(Fix.RETRY, Fix.CLUSTER_SETTINGS), places.row)
    assertEquals(emptyList<Fix>(), places.details)
    // A folded strip has room for the first one only.
    assertEquals(listOf(Fix.RETRY), places.folded)
  }

  @Test
  fun aThirdFixWaitsUnderTheDetails() {
    val places = fixPlaces(three, details = true)
    assertEquals(three.take(2), places.row)
    assertEquals(listOf(Fix.SEE_ACCESS), places.details)
    assertEquals(listOf(Fix.RETRY), places.folded)
  }

  @Test
  fun withoutDetailsEveryFixIsOnTheRow() {
    for (n in 2..3) {
      val places = fixPlaces(three.take(n), details = false)
      assertEquals(three.take(n), places.row)
      assertEquals(emptyList<Fix>(), places.details)
      assertEquals(listOf(Fix.RETRY), places.folded)
    }
  }
}
