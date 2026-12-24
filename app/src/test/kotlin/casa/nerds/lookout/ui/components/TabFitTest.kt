package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labels in dp as a 411 dp emulator draws them (labelLarge), at font 1.0 and 2.0. */
class TabFitTest {
  private val device = 411.4f

  /** A label of [words], a space apart. */
  private fun label(vararg words: Float, space: Float = 3.6f, enabled: Boolean = true): TabFit.Label {
    var x = 0f
    val extents = words.map { w -> (x..x + w).also { x += w + space } }
    return TabFit.Label(extents.last().endInclusive, extents, enabled)
  }

  private val overview = label(62.9f)
  private val pods = label(33.6f, 16.9f) // Pods 24
  private val system = label(48.8f)
  private val metrics = label(49.5f)
  private val events = label(45.2f, 8f, enabled = false) // Events 0, disabled
  private val yaml = label(38.9f)
  private val machine = listOf(overview, pods, system, events, yaml)
  private val machineWithMetrics = listOf(overview, pods, system, metrics, events, yaml)
  private val pod = listOf(overview, metrics, events, yaml)

  private val machineLarge = listOf(label(117.3f), label(63f, 31.9f, space = 7.2f), label(91.3f), label(85.2f, 15f, space = 7.2f, enabled = false), label(72.4f))
  private val podLarge = listOf(label(117.3f), label(93.3f), label(85.2f, 15f, space = 7.2f, enabled = false), label(72.4f))

  private fun starts(fit: TabFit.Fit) = fit.widths.indices.map { i -> fit.widths.take(i).sum() + fit.rooms[i].first }

  /** Whether [edge] cuts a word of three glyphs or more, a glyph in from its ends, of a label with [TabFit.PEEK] on each side. */
  private fun cuts(labels: List<TabFit.Label>, fit: TabFit.Fit, edge: Float, atEnd: Boolean) =
    labels.indices.any { i ->
      val from = starts(fit)[i]
      val shown = if (atEnd) edge - from else from + labels[i].width - edge
      shown >= TabFit.PEEK && labels[i].width - shown >= TabFit.PEEK &&
        labels[i].words.any { it.endInclusive - it.start >= TabFit.WORD && edge >= from + it.start + TabFit.GLYPH && edge <= from + it.endInclusive - TabFit.GLYPH }
    }

  /** The label under [edge]. */
  private fun under(labels: List<TabFit.Label>, fit: TabFit.Fit, edge: Float) = labels.indices.single { starts(fit)[it] <= edge && edge <= starts(fit)[it] + labels[it].width }

  /** With each tab selected in turn: its label is whole in view, and each edge stands at its end of the row or cuts a word. */
  private fun showsItScrolls(labels: List<TabFit.Label>, row: Float) {
    val fit = TabFit.fit(labels, row)
    assertTrue(fit.scrolls)
    val starts = starts(fit)
    for (selected in labels.indices) {
      val at = TabFit.offset(labels, fit, row, selected)
      assertTrue("tab $selected in view", starts[selected] >= at && starts[selected] + labels[selected].width <= at + row)
      // Each edge stands at its end of the row, where the gutter shows, or cuts a word.
      assertTrue("start with tab $selected", at == 0f || cuts(labels, fit, at, atEnd = false))
      assertTrue("end with tab $selected", at == fit.max || cuts(labels, fit, at + row, atEnd = true))
    }
    fit.rooms.drop(1).forEach { (before, _) -> assertTrue(before in TabFit.TIGHT..TabFit.WIDEST) }
    assertEquals(TabFit.EDGE, fit.rooms.first().first, 0.01f)
    // At rest and at its end the row keeps the gutter.
    assertEquals(0f, TabFit.offset(labels, fit, row, 0), 0f)
    assertEquals(fit.max, TabFit.offset(labels, fit, row, labels.lastIndex), 0.01f)
  }

  @Test
  fun aWebhookDownIsInSightOnAPhone() {
    // The glyph and its gap, 16 dp, are the start of the label "Admission 3".
    val admission = label(16f + 65.4f, 8f)
    assertFalse(TabFit.fit(listOf(overview, metrics, label(45.2f, 16.9f), yaml, admission), device).scrolls)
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
  fun atRestTheCutWordIsOfATabThatTakesATapWhenOneCanBe() {
    // The pod's YAML can be cut past its disabled Events; on the machine, with the gutter kept, only Events can.
    val fit = TabFit.fit(podLarge, device)
    assertTrue(podLarge[under(podLarge, fit, device)].enabled)
    val machine = TabFit.fit(machineLarge, device)
    assertFalse(machineLarge[under(machineLarge, machine, device)].enabled)
  }

  @Test
  fun fourLongTabsStandWhereTheyCutAWordEachSide() {
    // Rooms of 16 dp: labels start at 16, 148, 280 and 412 in a row of 528 that scrolls 228.
    val labels = List(4) { label(100f) }
    val fit = TabFit.fit(labels, 300f)
    assertTrue(fit.scrolls)
    fit.rooms.forEach { (before, after) -> assertEquals(16f, before, 0f); assertEquals(16f, after, 0f) }
    assertEquals(228f, fit.max, 0f)
    // Centered, the second and third stand at 48 and 180: each edge falls 32 dp before the end of a label.
    assertEquals(listOf(0f, 48f, 180f, 228f), labels.indices.map { TabFit.offset(labels, fit, 300f, it) })
  }

  @Test
  fun aLabelWiderThanTheRowIsCentered() {
    val labels = listOf(label(500f), label(40f))
    val fit = TabFit.fit(labels, device)
    assertTrue(fit.scrolls)
    assertEquals(16f + 250f - device / 2, TabFit.offset(labels, fit, device, 0), 0.01f)
  }

  @Test
  fun oneTabFits() {
    assertFalse(TabFit.fit(listOf(overview), device).scrolls)
  }

  @Test
  fun aNarrowRowScrollsAndCutsALabelAtEachEdgeWithMore() {
    // At 300 dp no room lets every tab cut a word of three glyphs: some edges cut a shorter word, a glyph in.
    val row = 300f
    val fit = TabFit.fit(machineWithMetrics, row)
    assertTrue(fit.scrolls)
    val starts = starts(fit)
    for (selected in machineWithMetrics.indices) {
      val at = TabFit.offset(machineWithMetrics, fit, row, selected)
      assertTrue(starts[selected] >= at && starts[selected] + machineWithMetrics[selected].width <= at + row)
      fun inLabel(edge: Float) = machineWithMetrics.indices.any { i -> machineWithMetrics[i].words.any { edge >= starts[i] + it.start + TabFit.GLYPH && edge <= starts[i] + it.endInclusive - TabFit.GLYPH } }
      assertTrue("start with tab $selected", at == 0f || inLabel(at))
      assertTrue("end with tab $selected", at == fit.max || inLabel(at + row))
    }
    assertEquals(0f, TabFit.offset(machineWithMetrics, fit, row, 0), 0f)
    assertEquals(fit.max, TabFit.offset(machineWithMetrics, fit, row, machineWithMetrics.lastIndex), 0f)
  }

  @Test
  fun anEndOfTheRowNearestTheCenterWins() {
    // Pods, selected on the machine at font 2.0, centers a little past the start, where the row at rest already cuts.
    val fit = TabFit.fit(machineLarge, device)
    assertEquals(0f, TabFit.offset(machineLarge, fit, device, 1), 0f)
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
    assertEquals(TabFit.Fit(false, emptyList(), emptyList(), emptyList(), 0f), TabFit.fit(emptyList(), device))
  }
}
