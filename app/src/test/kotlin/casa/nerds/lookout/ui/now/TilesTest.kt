package casa.nerds.lookout.ui.now

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class TilesTest {

  @Test
  fun aPhoneAndAListAsWideKeepThreeTilesARow() {
    assertEquals(3, tilesPerRow(null))
    assertEquals(3, tilesPerRow(360.dp))
    assertEquals(3, tilesPerRow(400.dp))
    assertEquals(3, tilesPerRow(152.dp))
  }

  @Test
  fun aListDraggedWiderTakesMoreSevenAtMost() {
    assertEquals(4, tilesPerRow(480.dp))
    assertEquals(5, tilesPerRow(600.dp))
    assertEquals(7, tilesPerRow(1000.dp))
  }

  @Test
  fun aShortWindowTakesFourTilesARowInAListAsWideAsAPhone() {
    assertEquals(4, tilesPerRow(400.dp, short = true))
    assertEquals(3, tilesPerRow(null, short = true))
    assertEquals(7, tilesPerRow(800.dp, short = true))
  }

  @Test
  fun noTileIsLeftAloneOnItsRowWhereOneMoreFits() {
    assertEquals("seven tiles in 400 dp: two rows of four", 4, tilesPerRow(400.dp, tiles = 7))
    assertEquals("six: two rows of three", 3, tilesPerRow(400.dp, tiles = 6))
    assertEquals("a phone keeps three", 3, tilesPerRow(null, tiles = 7))
    assertEquals("no room for a fourth", 3, tilesPerRow(360.dp, tiles = 7))
  }
}
