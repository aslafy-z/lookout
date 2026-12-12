package casa.nerds.lookout.store

import casa.nerds.lookout.kube.FleetGrouping
import org.junit.Assert.assertEquals
import org.junit.Test

class MachinesViewStoreTest {

  @Test
  fun aNewLabelHandsTheGroupingBackToTheTabAndTheSameLabelKeepsIt() {
    val prefs = FakePrefs()
    val store = MachinesViewStore(prefs)
    store.change("c") { it.copy(grouping = FleetGrouping.ZONE) }
    store.change("c") { it.withPoolLabel("team") }
    assertEquals(MachinesView(poolLabel = "team"), store.of("c"))

    store.change("c") { it.copy(grouping = FleetGrouping.NONE, grid = true) }
    store.change("c") { it.withPoolLabel("team") }
    assertEquals(MachinesView(FleetGrouping.NONE, true, "team"), store.of("c"))
    // Kept as it reads back.
    assertEquals(store.of("c"), MachinesViewStore(prefs).of("c"))

    store.change("c") { it.withPoolLabel(null) }
    assertEquals(MachinesView(grid = true), store.of("c"))
  }
}
