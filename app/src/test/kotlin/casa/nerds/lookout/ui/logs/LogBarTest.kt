package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogBarTest {

  @Test
  fun aPodOfOneContainerHasNothingToPick() {
    for (place in LogPlace.entries) assertEquals(LogSelector.NONE, logSelector(place, pods = 1, containers = 1))
  }

  @Test
  fun aTalosLogHasNothingToPick() {
    // A machine's service or its kernel: no pod, no container.
    for (place in LogPlace.entries) assertFalse(logSelector(place, pods = 0, containers = 0).shown)
  }

  @Test
  fun aPodOfTwoContainersPicksItsContainersAsChipsWhileTheyFit() {
    for (place in LogPlace.entries) assertEquals(LogSelector(pods = false, containers = ContainerPick.CHIPS), logSelector(place, pods = 1, containers = 2))
  }

  @Test
  fun aWorkloadOnAPhoneHasThePodsChipAndTheContainersMenu() {
    assertEquals(LogSelector(pods = true, containers = ContainerPick.MENU), logSelector(LogPlace.PHONE, pods = 24, containers = 2))
  }

  @Test
  fun aWorkloadInAPaneOrTheDockKeepsItsContainerChipsWhileTheyFit() {
    assertEquals(LogSelector(pods = true, containers = ContainerPick.CHIPS), logSelector(LogPlace.PANE, pods = 24, containers = 2))
    assertEquals(LogSelector(pods = true, containers = ContainerPick.CHIPS), logSelector(LogPlace.DOCK, pods = 24, containers = 2))
  }

  @Test
  fun aPodShownAloneKeepsThePodsChipOnceItIsTheLastOne() {
    // A rollout or a scale down left one pod: the chip is the way back to the others.
    assertTrue(logSelector(LogPlace.PHONE, pods = 1, containers = 1, alone = true).pods)
  }

  @Test
  fun aWorkloadOfOneContainerHasThePodsChipAlone() {
    assertEquals(LogSelector(pods = true, containers = ContainerPick.NONE), logSelector(LogPlace.PHONE, pods = 3, containers = 1))
  }

  @Test
  fun theClockShowsWhereThereIsAnotherRunOrAStore() {
    assertFalse(logTools(store = false, previous = false, live = true, follows = true, fontScale = 1f).clock)
    assertTrue(logTools(store = true, previous = false, live = true, follows = true, fontScale = 1f).clock)
    assertTrue(logTools(store = false, previous = true, live = true, follows = true, fontScale = 1f).clock)
    // Reading a previous run, the clock is the way back to live.
    assertTrue(logTools(store = false, previous = false, live = false, follows = false, fontScale = 1f).clock)
  }

  @Test
  fun atALargeFontTheClockJoinsTheMenu() {
    val tools = logTools(store = true, previous = true, live = true, follows = true, fontScale = 1.5f)
    assertTrue(tools.clock)
    assertTrue(tools.clockInMenu)
    assertFalse(logTools(store = true, previous = true, live = true, follows = true, fontScale = 1.3f).clockInMenu)
  }

  @Test
  fun onANarrowPhoneTheClockJoinsTheMenu() {
    // The filter keeps its room beside the errors chip, Pause and the menu.
    assertTrue(logTools(store = true, previous = false, live = true, follows = true, fontScale = 1f, narrow = true).clockInMenu)
  }

  @Test
  fun pauseShowsOnlyOnALogThatFollows() {
    assertTrue(logTools(store = false, previous = false, live = true, follows = true, fontScale = 1f).pause)
    assertFalse(logTools(store = false, previous = false, live = true, follows = false, fontScale = 1f).pause)
  }
}
