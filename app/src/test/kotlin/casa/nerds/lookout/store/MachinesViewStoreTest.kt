package casa.nerds.lookout.store

import casa.nerds.lookout.kube.FleetGrouping
import casa.nerds.lookout.kube.FleetLayoutChoice
import casa.nerds.lookout.kube.FleetList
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

  @Test
  fun theLayoutIsOneChoiceKeptForTheCluster() {
    val prefs = FakePrefs()
    val store = MachinesViewStore(prefs)
    assertEquals(FleetLayoutChoice.AUTOMATIC, store.of("c").layout)
    store.change("c") { it.withLayout(FleetLayoutChoice.GRID) }
    assertEquals(MachinesView(grid = true, list = FleetList.ROWS), store.of("c"))
    assertEquals(FleetLayoutChoice.GRID, MachinesViewStore(prefs).of("c").layout)
    store.change("c") { it.withLayout(FleetLayoutChoice.CARDS) }
    assertEquals(FleetLayoutChoice.CARDS, MachinesViewStore(prefs).of("c").layout)
    // Automatic gives the choice back to the number of machines: nothing is left to keep.
    store.change("c") { it.withLayout(FleetLayoutChoice.AUTOMATIC) }
    assertEquals(MachinesView(), store.of("c"))
    // A grid an earlier version kept, with no layout, is the grid.
    assertEquals(FleetLayoutChoice.GRID, MachinesView.read("ZONE\ngrid\nteam").layout)
    assertEquals(FleetList.ROWS, MachinesView(grid = true).shownAs)
  }
}
