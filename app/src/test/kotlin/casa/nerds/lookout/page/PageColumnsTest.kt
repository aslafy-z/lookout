package casa.nerds.lookout.page

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class PageColumnsTest {

  @Test
  fun aPhoneWidthIsOneColumn() {
    assertEquals(listOf(0..2), pageColumns(412.dp, hasTop = false, listOf(3, 4, 5)))
    assertEquals(listOf(0..2), pageColumns(599.dp, hasTop = true, listOf(3, 4, 5)))
    assertEquals(emptyList<IntRange>(), pageColumns(412.dp, hasTop = true, emptyList()))
  }

  @Test
  fun fromSixHundredTheSectionsShareTwoColumnsInOrder() {
    assertEquals(listOf(0..1, 2..2), pageColumns(800.dp, hasTop = false, listOf(3, 4, 6)))
    assertEquals(listOf(0..0, 1..3), pageColumns(800.dp, hasTop = false, listOf(10, 2, 2, 2)))
    assertEquals("one section cannot be split", listOf(0..0), pageColumns(800.dp, hasTop = false, listOf(9)))
  }

  @Test
  fun whatStandsAboveTheSectionsKeepsTheFirstColumn() {
    assertEquals("the sections have the second", listOf(0..2), pageColumns(800.dp, hasTop = true, listOf(3, 4, 5)))
    assertEquals("and share the two others of a very wide pane", listOf(0..1, 2..2), pageColumns(1200.dp, hasTop = true, listOf(3, 4, 6)))
  }

  @Test
  fun aVeryWidePaneHasThreeColumns() {
    assertEquals(listOf(0..0, 1..1, 2..2), pageColumns(1200.dp, hasTop = false, listOf(4, 4, 4)))
    assertEquals("every column gets a section", listOf(0..1, 2..2, 3..3), pageColumns(1200.dp, hasTop = false, listOf(1, 1, 1, 30)))
    assertEquals("no more columns than sections", listOf(0..0, 1..1), pageColumns(1200.dp, hasTop = false, listOf(4, 4)))
  }
}
