package casa.nerds.lookout.data

import casa.nerds.lookout.store.ClusterColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionTest {
  @Test
  fun aClusterNotInProductionNeverWaitsForItsName() {
    assertTrue(Production.passes(production = false, name = "shop-prod", typed = ""))
  }

  @Test
  fun aProductionChangeWaitsForTheExactName() {
    assertFalse(Production.passes(production = true, name = "shop-prod", typed = ""))
    assertFalse(Production.passes(production = true, name = "shop-prod", typed = "shop"))
    assertFalse(Production.passes(production = true, name = "shop-prod", typed = "Shop-Prod"))
    assertFalse(Production.passes(production = true, name = "shop-prod", typed = "shop-prod-2"))
    assertTrue(Production.passes(production = true, name = "shop-prod", typed = "shop-prod"))
    // A space a keyboard adds after a word is not a different name.
    assertTrue(Production.passes(production = true, name = "shop-prod", typed = "shop-prod "))
  }

  @Test
  fun turningProductionOnOffersReadOnlyAndRedOnlyWhereNotSetYet() {
    assertEquals(Production.Offer(readOnly = true, red = true), Production.offer(readOnly = false, color = null))
    assertEquals(Production.Offer(readOnly = false, red = false), Production.offer(readOnly = true, color = ClusterColor.GREEN))
    assertEquals(Production.Offer(readOnly = true, red = false), Production.offer(readOnly = false, color = ClusterColor.RED))
  }
}
