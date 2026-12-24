package casa.nerds.lookout.ui.objects

import org.junit.Assert.assertEquals
import org.junit.Test

class StatsARowTest {
  /** The room between the gutters of a phone 411 dp wide, and of one 360 dp wide. */
  private val phone = 379f
  private val narrow = 328f

  /** About the width of "revision" at the normal font, and of "programmed" at 1.6, in dp. */
  private val short = 48f
  private val long = 104f

  @Test
  fun fourShortLabelsShareAPhone() {
    assertEquals(4, statsARow(4, phone, short))
    assertEquals(4, statsARow(4, narrow, short))
  }

  @Test
  fun aLabelThatWouldBeCutTakesTwoRowsOfTwo() {
    assertEquals(2, statsARow(4, phone, short * 1.6f))
    assertEquals(2, statsARow(4, narrow, short * 1.3f))
    assertEquals(2, statsARow(3, phone, long))
  }

  @Test
  fun threeStayTogetherWhileTheirLabelsFit() = assertEquals(3, statsARow(3, phone, short * 1.6f))

  @Test
  fun noRowEndsOnATileAloneWhereOneLessFits() {
    assertEquals(3, statsARow(5, phone, short))
    assertEquals(4, statsARow(6, phone, short))
  }

  @Test
  fun aWideWindowStillHoldsFour() = assertEquals(4, statsARow(8, 1200f, short))

  @Test
  fun aTileAlwaysHasAPlace() = assertEquals(1, statsARow(2, 80f, 200f))
}
