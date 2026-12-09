package casa.nerds.lookout.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SheetTest {

  @Test
  fun aSheetStandsOverThePaneThatAskedForIt() {
    assertEquals("the list of a landscape tablet", (-360).dp, sheetOffset(window = 1280.dp, width = 560.dp, start = 80.dp, end = 480.dp))
    assertEquals("its right pane", 240.dp, sheetOffset(window = 1280.dp, width = 560.dp, start = 480.dp, end = 1280.dp))
  }

  @Test
  fun itNeverLeavesTheWindow() {
    assertEquals("a pane narrower than the sheet, at the edge", (-420).dp, sheetOffset(window = 1400.dp, width = 560.dp, start = 0.dp, end = 152.dp))
  }

  @Test
  fun aWindowWithoutRoomForTwoSheetsHasItInItsMiddle() {
    assertEquals("the right pane of a portrait tablet", 0.dp, sheetOffset(window = 800.dp, width = 560.dp, start = 400.dp, end = 800.dp))
    assertEquals("its list", 0.dp, sheetOffset(window = 800.dp, width = 560.dp, start = 0.dp, end = 400.dp))
    assertEquals("a pane as wide as the sheet keeps it", 200.dp, sheetOffset(window = 1000.dp, width = 560.dp, start = 400.dp, end = 1000.dp))
    assertEquals("a window as wide as the sheet", 0.dp, sheetOffset(window = 560.dp, width = 560.dp, start = 280.dp, end = 560.dp))
  }
}
