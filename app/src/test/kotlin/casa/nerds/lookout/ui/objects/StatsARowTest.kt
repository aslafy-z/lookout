package casa.nerds.lookout.ui.objects

import org.junit.Assert.assertEquals
import org.junit.Test

class StatsARowTest {
  /** The room between the gutters of a phone 411 dp wide, and of one 360 dp wide. */
  private val phone = 379f
  private val narrow = 328f

  @Test
  fun fourShareAPhoneAtItsNormalFont() {
    assertEquals(4, statsARow(4, phone, 1f))
    assertEquals(4, statsARow(4, narrow, 1f))
    assertEquals(4, statsARow(4, phone, 1.15f))
  }

  @Test
  fun aLargeFontTakesTwoRowsOfTwo() {
    for (font in listOf(1.3f, 1.6f, 2f)) assertEquals("at $font", 2, statsARow(4, phone, font))
    assertEquals(2, statsARow(4, narrow, 1.3f))
  }

  @Test
  fun threeStayTogetherWhileTheirLabelsFit() {
    assertEquals(3, statsARow(3, phone, 1.6f))
    assertEquals(2, statsARow(3, narrow, 2f))
  }

  @Test
  fun noRowEndsOnATileAloneWhereOneLessFits() {
    assertEquals(3, statsARow(5, phone, 1f))
    assertEquals(4, statsARow(6, phone, 1f))
  }

  @Test
  fun aWideWindowStillHoldsFour() = assertEquals(4, statsARow(8, 1200f, 1f))
}
