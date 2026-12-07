package casa.nerds.lookout.widget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The sizes of a phone's launcher, in dp: 2 by 2 cells, 4 by 2, 4 by 3 and 4 by 4. */
class WidgetSizeTest {
  @Test
  fun aWidgetTakesTheLargestSizeThatFits() {
    assertEquals(WidgetSize.SMALL, WidgetSize.fitting(170f, 235f))
    assertEquals(WidgetSize.MEDIUM, WidgetSize.fitting(362f, 235f))
    assertEquals(WidgetSize.TALL, WidgetSize.fitting(362f, 359f))
    assertEquals(WidgetSize.LARGE, WidgetSize.fitting(362f, 481f))
  }

  @Test
  fun aNarrowWidgetStaysSmallHoweverTall() = assertEquals(WidgetSize.SMALL, WidgetSize.fitting(170f, 481f))
}
