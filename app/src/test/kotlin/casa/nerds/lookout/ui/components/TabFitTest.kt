package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Label widths in dp as a 411 dp emulator draws them (labelLarge), at font 1.0 and 2.0. */
class TabFitTest {
  private val device = 411.4f

  private val machine = listOf(62.9f, 54.1f, 48.8f, 56.8f, 38.9f) // Overview, Pods 24, System, Events 0, YAML
  private val machineWithMetrics = listOf(62.9f, 54.1f, 48.8f, 49.5f, 56.8f, 38.9f)
  private val pod = listOf(62.9f, 49.5f, 56.8f, 38.9f) // Overview, Metrics, Events 0, YAML
  private val machineLarge = listOf(117.3f, 102.1f, 91.3f, 107.4f, 72.4f)
  private val podLarge = listOf(117.3f, 93.3f, 107.4f, 72.4f)

  /** The room on each side of each label. */
  private fun rooms(labels: List<Float>, fit: TabFit.Fit) = labels.zip(fit.widths) { l, w -> (w - l) / 2 }

  /** How much of the label under the end of the row shows and hides, with the row at its start; null when the end falls between labels. */
  private fun cut(labels: List<Float>, fit: TabFit.Fit, row: Float): Pair<Float, Float>? {
    var x = 0f
    for ((label, width) in labels.zip(fit.widths)) {
      val start = x + (width - label) / 2
      if (row < x + width) return if (row > start && row < start + label) (row - start) to (start + label - row) else null
      x += width
    }
    return null
  }

  @Test
  fun anObjectsTabsShareTheDevicesRow() {
    val fit = TabFit.fit(pod, device, spread = true)
    assertFalse(fit.scrolls)
    assertEquals(device, fit.widths.sum(), 0.01f)
    rooms(pod, fit).forEach { assertEquals(rooms(pod, fit).first(), it, 0.01f) }
    assertTrue(rooms(pod, fit).first() >= TabFit.ROOMY)
  }

  @Test
  fun aMachinesFiveTabsFitWithLessRoom() {
    val fit = TabFit.fit(machine, device, spread = true)
    assertFalse(fit.scrolls)
    assertEquals(device, fit.widths.sum(), 0.01f)
    rooms(machine, fit).forEach { assertTrue(it in TabFit.TIGHT..TabFit.ROOMY) }
  }

  @Test
  fun aMachinesSixTabsScrollAndCutALabelAtTheEnd() {
    val fit = TabFit.fit(machineWithMetrics, device, spread = true)
    assertTrue(fit.scrolls)
    assertTrue(fit.widths.sum() > device)
    val (shown, hidden) = cut(machineWithMetrics, fit, device)!!
    assertTrue(shown >= TabFit.PEEK && hidden >= TabFit.PEEK)
  }

  @Test
  fun atFontTwoTheRowsScrollAndCutALabelAtTheEnd() {
    for (labels in listOf(machineLarge, podLarge)) {
      val fit = TabFit.fit(labels, device, spread = true)
      assertTrue(fit.scrolls)
      val (shown, hidden) = cut(labels, fit, device)!!
      assertTrue(shown >= TabFit.PEEK && hidden >= TabFit.PEEK)
      rooms(labels, fit).forEach { assertTrue(it in TabFit.TIGHT..TabFit.WIDEST) }
    }
  }

  @Test
  fun aNarrowDeviceScrollsTheMachinesFiveTabs() {
    val fit = TabFit.fit(machine, 360f, spread = true)
    assertTrue(fit.scrolls)
    assertTrue(cut(machine, fit, 360f) != null)
  }

  @Test
  fun aWidePaneKeepsMaterialsRoomFromItsStart() {
    val fit = TabFit.fit(machine, 600f, spread = false)
    assertFalse(fit.scrolls)
    rooms(machine, fit).forEach { assertEquals(TabFit.ROOMY, it, 0.01f) }
    assertTrue(fit.widths.sum() < 600f)
  }

  @Test
  fun twoTabsFitAtFontTwo() {
    assertFalse(TabFit.fit(listOf(117.3f, 72.4f), device, spread = true).scrolls)
  }

  @Test
  fun aRowNoRoomCanCutTakesMaterials() {
    // At any room the end of the row falls between the first label and the second.
    val labels = listOf(380f, 10f, 10f)
    val fit = TabFit.fit(labels, device, spread = true)
    assertTrue(fit.scrolls)
    rooms(labels, fit).forEach { assertEquals(TabFit.ROOMY, it, 0.01f) }
  }

  @Test
  fun noTabsTakeNoRoom() {
    assertEquals(TabFit.Fit(false, emptyList()), TabFit.fit(emptyList(), device, spread = true))
  }
}
