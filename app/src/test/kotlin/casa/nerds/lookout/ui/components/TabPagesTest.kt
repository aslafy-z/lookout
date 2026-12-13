package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TabPagesTest {
  private val object_ = listOf("overview", "events", "yaml")
  private val machine = listOf("overview", "pods", "system", "events", "yaml")

  @Test
  fun `a disabled tab is not a page`() {
    val p = TabPages(object_, listOf(true, false, true), held = "overview")
    assertEquals(listOf("overview", "yaml"), p.pages)
    assertEquals(2, p.size)
  }

  @Test
  fun `every tab is a page when all take a tap`() {
    assertEquals(object_, TabPages(object_, listOf(true, true, true), held = null).pages)
  }

  @Test
  fun `the row index of a page skips the disabled tab`() {
    val p = TabPages(object_, listOf(true, false, true), held = "overview")
    assertEquals(0, p.tabOf(0))
    assertEquals(2, p.tabOf(1))
  }

  @Test
  fun `the page of a row index skips the disabled tab`() {
    val p = TabPages(object_, listOf(true, false, true), held = "overview")
    assertEquals(0, p.pageOf(0))
    assertEquals(-1, p.pageOf(1))
    assertEquals(1, p.pageOf(2))
  }

  @Test
  fun `a machine with no pods and no events swipes Overview, System, YAML`() {
    val p = TabPages(machine, listOf(true, false, true, false, true), held = "overview")
    assertEquals(listOf("overview", "system", "yaml"), p.pages)
    assertEquals(listOf(0, 2, 4), (0 until p.size).map(p::tabOf))
    assertEquals(listOf(0, -1, 1, -1, 2), machine.indices.map(p::pageOf))
  }

  @Test
  fun `the tab shown stays a page once it empties`() {
    val p = TabPages(object_, listOf(true, false, true), held = "events")
    assertEquals(object_, p.pages)
    assertEquals(1, p.tabOf(1))
  }

  @Test
  fun `a tab coming back keeps the page shown by key`() {
    val before = TabPages(object_, listOf(true, false, true), held = "yaml")
    val after = TabPages(object_, listOf(true, true, true), held = "yaml")
    val shown = before.pages[1]
    assertEquals("yaml", shown)
    assertEquals(2, after.pages.indexOf(shown))
    assertEquals(2, after.tabOf(after.pages.indexOf(shown)))
  }

  @Test
  fun `a kept tab opens its page, a disabled or missing one the first`() {
    val p = TabPages(object_, listOf(true, false, true), held = null)
    assertEquals(1, p.initial("yaml"))
    assertEquals(0, p.initial("events"))
    assertEquals(0, p.initial("metrics"))
  }

  @Test
  fun `a page out of range maps to the first tab`() {
    val p = TabPages(object_, listOf(true, false, true), held = null)
    assertEquals(0, p.tabOf(5))
    assertEquals(0, p.tabOf(-1))
    assertEquals(-1, p.pageOf(7))
  }

  @Test
  fun `no tabs give no pages`() {
    val p = TabPages(emptyList<String>(), emptyList(), held = null)
    assertEquals(0, p.size)
    assertEquals(0, p.initial("overview"))
  }
}
