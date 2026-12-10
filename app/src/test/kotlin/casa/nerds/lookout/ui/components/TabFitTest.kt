package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labels in dp as a 411 dp emulator draws them (labelLarge), at font 1.0 and 2.0. */
class TabFitTest {
  private val device = 411.4f

  /** A label of [words], a space apart. */
  private fun label(vararg words: Float, space: Float = 3.6f): TabFit.Label {
    var x = 0f
    val extents = words.map { w -> (x..x + w).also { x += w + space } }
    return TabFit.Label(extents.last().endInclusive, extents)
  }

  private val overview = label(62.9f)
  private val pods = label(33.6f, 16.9f) // Pods 24
  private val system = label(48.8f)
  private val metrics = label(49.5f)
  private val events = label(45.2f, 8f) // Events 0
  private val yaml = label(38.9f)
  private val machine = listOf(overview, pods, system, events, yaml)
  private val machineWithMetrics = listOf(overview, pods, system, metrics, events, yaml)
  private val pod = listOf(overview, metrics, events, yaml)

  private val machineLarge = listOf(label(117.3f), label(63f, 31.9f, space = 7.2f), label(91.3f), label(85.2f, 15f, space = 7.2f), label(72.4f))
  private val podLarge = listOf(label(117.3f), label(93.3f), label(85.2f, 15f, space = 7.2f), label(72.4f))

  private fun starts(fit: TabFit.Fit) = fit.widths.indices.map { i -> fit.widths.take(i).sum() + fit.rooms[i].first }

  /** Whether [edge] cuts a word of a label that keeps [TabFit.PEEK] in view, on the side of [atEnd]. */
  private fun cuts(labels: List<TabFit.Label>, fit: TabFit.Fit, edge: Float, atEnd: Boolean) =
    labels.indices.any { i ->
      val from = starts(fit)[i]
      val shown = if (atEnd) edge - from else from + labels[i].width - edge
      shown >= TabFit.PEEK && labels[i].words.any { edge >= from + it.start + TabFit.GLYPH && edge <= from + it.endInclusive - TabFit.GLYPH }
    }

  /** With each tab selected in turn: its label is whole in view, and each edge with a label past it cuts a word. */
  private fun showsItScrolls(labels: List<TabFit.Label>, row: Float) {
    val fit = TabFit.fit(labels, row)
    assertTrue(fit.scrolls)
    val starts = starts(fit)
    for (selected in labels.indices) {
      val at = TabFit.offset(labels, fit, row, selected)
      assertTrue("tab $selected in view", starts[selected] >= at && starts[selected] + labels[selected].width <= at + row)
      if (starts.first() < at) assertTrue("start cut with tab $selected", cuts(labels, fit, at, atEnd = false))
      if (starts.last() + labels.last().width > at + row) assertTrue("end cut with tab $selected", cuts(labels, fit, at + row, atEnd = true))
    }
    fit.rooms.drop(1).forEach { (before, _) -> assertTrue(before in TabFit.TIGHT..TabFit.WIDEST) }
    assertEquals(TabFit.EDGE, fit.rooms.first().first, 0.01f)
  }

  @Test
  fun anObjectsTabsKeepTheGutterAndSpreadToTheWidestRoom() {
    val fit = TabFit.fit(pod, device)
    assertFalse(fit.scrolls)
    assertEquals(TabFit.EDGE, fit.rooms.first().first, 0.01f)
    assertEquals(TabFit.EDGE, fit.rooms.last().second, 0.01f)
    fit.rooms.drop(1).forEach { (before, _) -> assertEquals(TabFit.WIDEST, before, 0.01f) }
    assertTrue(fit.widths.sum() <= device)
  }

  @Test
  fun aMachinesFiveTabsFitWithLessRoomAlike() {
    val fit = TabFit.fit(machine, device)
    assertFalse(fit.scrolls)
    assertEquals(device, fit.widths.sum(), 0.01f)
    fit.rooms.forEach { (before, after) -> assertEquals(before, after, 0.01f); assertTrue(before in TabFit.TIGHT..TabFit.ROOMY) }
  }

  @Test
  fun aMachinesSixTabsFitAtTheLeastRoom() {
    val fit = TabFit.fit(machineWithMetrics, device)
    assertFalse(fit.scrolls)
    assertEquals(device, fit.widths.sum(), 0.01f)
    fit.rooms.forEach { (before, _) -> assertTrue(before >= TabFit.TIGHT) }
  }

  @Test
  fun aRowThatFitsNeverMoves() {
    val fit = TabFit.fit(machine, device)
    machine.indices.forEach { assertEquals(0f, TabFit.offset(machine, fit, device, it), 0f) }
  }

  @Test
  fun atFontTwoTheRowsScrollAndCutAWordAtEachEdgeWithMore() {
    showsItScrolls(machineLarge, device)
    showsItScrolls(podLarge, device)
  }

  @Test
  fun aNarrowRowScrollsAndCutsAWordAtEachEdgeWithMore() {
    showsItScrolls(machineWithMetrics, 300f)
  }

  @Test
  fun aWidePaneKeepsItsTabsFromTheStart() {
    val fit = TabFit.fit(machine, 840f)
    assertFalse(fit.scrolls)
    fit.rooms.drop(1).forEach { (before, _) -> assertEquals(TabFit.WIDEST, before, 0.01f) }
    assertTrue(fit.widths.sum() < 840f)
  }

  @Test
  fun twoTabsFitAtFontTwo() {
    assertFalse(TabFit.fit(listOf(label(117.3f), label(72.4f)), device).scrolls)
  }

  @Test
  fun aRowNoPlaceCanCutTakesMaterialsRoomAndCentersTheTab() {
    // Words too short to cut: the edges always fall between them.
    val labels = List(12) { label(10f) }
    val fit = TabFit.fit(labels, 100f)
    assertTrue(fit.scrolls)
    fit.rooms.drop(1).forEach { (before, _) -> assertEquals(TabFit.ROOMY, before, 0.01f) }
    val start = starts(fit)[6]
    assertEquals(start + 5f - 50f, TabFit.offset(labels, fit, 100f, 6), 0.01f)
  }

  @Test
  fun noTabsTakeNoRoom() {
    assertEquals(TabFit.Fit(false, emptyList(), emptyList()), TabFit.fit(emptyList(), device))
  }
}
