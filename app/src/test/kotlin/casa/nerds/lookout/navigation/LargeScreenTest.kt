package casa.nerds.lookout.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeScreenTest {

  @Test
  fun aPhoneEitherWayUpIsLeftAsItIs() {
    for ((w, h) in listOf(412 to 915, 915 to 412, 448 to 998, 599 to 1200, 1000 to 479)) {
      val s = LargeScreen.of(w.dp, h.dp)
      assertEquals("$w x $h", NavPlace.PHONE, s.nav)
      assertFalse("$w x $h", s.twoPanes)
      assertEquals("$w x $h", WidePlace.ALONE, s.wide)
    }
  }

  @Test
  fun aWindowTooNarrowForTwoPanesHasOnePaneOverABar() {
    for (w in listOf(600, 704, 719)) {
      val s = LargeScreen.of(w.dp, 960.dp)
      assertEquals("$w", NavPlace.BAR, s.nav)
      assertFalse("$w", s.twoPanes)
      assertEquals("$w", WidePlace.ALONE, s.wide)
      assertTrue("$w", s.anchors.isEmpty())
    }
  }

  @Test
  fun theRailComesWhenTwoPanesOfFourHundredFitBesideIt() {
    assertEquals(NavPlace.BAR, LargeScreen.of(879.dp, 700.dp).nav)
    assertEquals(NavPlace.RAIL, LargeScreen.of(880.dp, 700.dp).nav)
    assertEquals("the list keeps its width across the change", LargeScreen.of(879.dp, 700.dp).anchors[ListAnchor.FULL], LargeScreen.of(880.dp, 700.dp).anchors[ListAnchor.FULL])
  }

  @Test
  fun twoPanesFromTwoPhoneWidths() {
    val narrow = LargeScreen.of(720.dp, 700.dp)
    assertTrue(narrow.twoPanes)
    assertEquals(360.dp, narrow.anchors[ListAnchor.FULL])
    assertNull("half is the full list there", narrow.anchors[ListAnchor.HALF])
    val tablet = LargeScreen.of(1280.dp, 800.dp)
    assertEquals(mapOf(ListAnchor.FOLDED to 0.dp, ListAnchor.COMPACT to 152.dp, ListAnchor.FULL to 400.dp, ListAnchor.HALF to 600.dp), tablet.anchors)
    assertEquals("the list does not grow with the window", 400.dp, LargeScreen.of(1600.dp, 1000.dp).anchors[ListAnchor.FULL])
  }

  @Test
  fun aWideAndShortWindowPutsALogBesideTheListAndATallOneDocksIt() {
    assertEquals("landscape tablet", WidePlace.BESIDE, LargeScreen.of(1280.dp, 800.dp).wide)
    assertEquals("4:3 foldable, unfolded", WidePlace.BESIDE, LargeScreen.of(933.dp, 704.dp).wide)
    assertEquals("small foldable, unfolded", WidePlace.BESIDE, LargeScreen.of(841.dp, 701.dp).wide)
    assertEquals("portrait tablet", WidePlace.DOCK, LargeScreen.of(800.dp, 1280.dp).wide)
    assertEquals("near-square foldable: the bar leaves the panes and a dock no room", WidePlace.BESIDE, LargeScreen.of(859.dp, 954.dp).wide)
    assertEquals("large tablet", WidePlace.DOCK, LargeScreen.of(1600.dp, 1000.dp).wide)
    assertEquals("rail", WidePlace.BESIDE, LargeScreen.of(1280.dp, 999.dp).wide)
    assertEquals("rail", WidePlace.DOCK, LargeScreen.of(1280.dp, 1000.dp).wide)
    assertEquals("bar", WidePlace.BESIDE, LargeScreen.of(870.dp, 1079.dp).wide)
    assertEquals("bar", WidePlace.DOCK, LargeScreen.of(870.dp, 1080.dp).wide)
  }

  @Test
  fun aDockOpensWithAboutADozenLinesUnderPanesThatHoldAnObjectPage() {
    // The pane area: the window less the status bar, the gesture bar and a bar of tabs.
    for ((w, h) in listOf(800 to 1280, 1600 to 1000, 870 to 1080, 1000 to 1600)) {
      val s = LargeScreen.of(w.dp, h.dp)
      assertEquals("$w x $h", WidePlace.DOCK, s.wide)
      val area = h.dp - 48.dp - (if (s.nav == NavPlace.BAR) LargeScreen.BAR_HEIGHT else 0.dp)
      val dock = dockHeight(area, dockFraction(area))
      assertTrue("$w x $h: panes ${area - dock}", area - dock >= 560.dp)
      // A header of two rows under a dock narrower than 1100 dp, one above; a line is 24 dp.
      val header = if (w >= 1100) 56.dp else 112.dp
      assertTrue("$w x $h: dock $dock", dock - header >= 24.dp * 11)
    }
  }

  @Test
  fun thePanesPartOnAVerticalFold() {
    val wide = LargeScreen.of(933.dp, 704.dp, Fold(vertical = true, at = 466.dp, halfOpened = false))
    assertEquals(NavPlace.RAIL, wide.nav)
    assertEquals("from the rail to the fold", 386.dp, wide.foldAt)
    assertEquals(mapOf(ListAnchor.FOLDED to 0.dp, ListAnchor.COMPACT to 152.dp, ListAnchor.FULL to 386.dp), wide.anchors)
    val square = LargeScreen.of(859.dp, 954.dp, Fold(vertical = true, at = 430.dp, halfOpened = false))
    assertEquals(NavPlace.BAR, square.nav)
    assertEquals(430.dp, square.anchors[ListAnchor.FULL])
    assertNull(square.anchors[ListAnchor.HALF])
    assertFalse(square.foldHalfOpened)
    assertTrue("a book", LargeScreen.of(859.dp, 954.dp, Fold(vertical = true, at = 430.dp, halfOpened = true)).foldHalfOpened)
  }

  @Test
  fun aFoldTooCloseToAnEdgeIsNotWhereThePanesPart() {
    val s = LargeScreen.of(1000.dp, 700.dp, Fold(vertical = true, at = 300.dp, halfOpened = false))
    assertNull(s.foldAt)
    assertEquals(400.dp, s.anchors[ListAnchor.FULL])
  }

  @Test
  fun aHorizontalFoldCarriesTheDockInATallWindow() {
    assertEquals(500.dp, LargeScreen.of(800.dp, 1100.dp, Fold(vertical = false, at = 500.dp, halfOpened = true)).dockFold)
    assertNull("too little above the fold for the panes", LargeScreen.of(859.dp, 954.dp, Fold(vertical = false, at = 440.dp, halfOpened = true)).dockFold)
    assertNull("too short for two panes over a dock", LargeScreen.of(841.dp, 701.dp, Fold(vertical = false, at = 350.dp, halfOpened = true)).dockFold)
    assertNull("one pane", LargeScreen.of(704.dp, 933.dp, Fold(vertical = false, at = 466.dp, halfOpened = false)).dockFold)
    assertNull("the bar takes 80 dp of what is under the fold", LargeScreen.of(800.dp, 1280.dp, Fold(vertical = false, at = 1050.dp, halfOpened = true)).dockFold)
    val hinge = LargeScreen.of(800.dp, 1280.dp, Fold(vertical = false, at = 640.dp, halfOpened = true, gap = 40.dp))
    assertEquals(640.dp, hinge.dockFold)
    assertEquals("the dock starts past the hinge", 40.dp, hinge.dockFoldGap)
    assertNull("no room for the dock past the hinge", LargeScreen.of(800.dp, 1280.dp, Fold(vertical = false, at = 990.dp, halfOpened = true, gap = 40.dp)).dockFold)
  }

  @Test
  fun theListNarrowsByItselfBesideWhatWantsTheWidth() {
    val wide = LargeScreen.of(1280.dp, 800.dp)
    assertEquals(ListAnchor.COMPACT, wide.restingAnchor(wantsWidth = true))
    assertEquals(ListAnchor.FULL, wide.restingAnchor(wantsWidth = false))
    assertEquals("a shell in a tall window", ListAnchor.COMPACT, LargeScreen.of(800.dp, 1280.dp).restingAnchor(wantsWidth = true))
  }

  @Test
  fun inABookWhatWantsTheWidthTakesTheHalfPastTheHinge() {
    val book = LargeScreen.of(841.dp, 701.dp, Fold(vertical = true, at = 420.dp, halfOpened = true))
    assertEquals("the fold is the one width", mapOf(ListAnchor.FULL to 420.dp), book.anchors)
    assertEquals("a log beside the list", ListAnchor.FULL, book.restingAnchor(wantsWidth = true))
    assertEquals(ListAnchor.FULL, book.restingAnchor(wantsWidth = false))
    assertEquals("no handle, so no gutter for one", 0.dp, handleGutter(book, ListAnchor.FULL))
    val flat = LargeScreen.of(841.dp, 701.dp, Fold(vertical = true, at = 420.dp, halfOpened = false))
    assertEquals("opened flat, the list narrows again", ListAnchor.COMPACT, flat.restingAnchor(wantsWidth = true))
    val panes = PaneState()
    panes.hold(flat, "log", wantsWidth = true, ListAnchor.FOLDED)
    assertEquals("a width held flat gives way in a book", ListAnchor.FULL, panes.anchorFor(book, "log", wantsWidth = true))
  }

  @Test
  fun aShellInATallWindowTakesTheRightPaneBesideACompactList() {
    val tall = LargeScreen.of(800.dp, 1280.dp)
    val shell = ShellKey("media", "jellyfin-0", "main", listOf("sh"))
    assertEquals(TwoPanes(list = 0, detail = 2), largePanes(listOf(Tabs, ObjectKey("Pod", "media", "jellyfin-0"), shell), ::paneOf, ::docks, tall.wide))
    assertEquals(ListAnchor.COMPACT, PaneState().anchorFor(tall, shell.toString(), wantsWidth(shell)))
  }

  @Test
  fun aDragSettlesOnTheNearestAnchorAheadOfIt() {
    val s = LargeScreen.of(1280.dp, 800.dp)
    assertEquals(ListAnchor.COMPACT, s.anchorNear(200.dp, 0.dp))
    assertEquals(ListAnchor.FULL, s.anchorNear(300.dp, 0.dp))
    assertEquals(ListAnchor.FOLDED, s.anchorNear(60.dp, 0.dp))
    assertEquals("a fling toward the rail", ListAnchor.FOLDED, s.anchorNear(200.dp, (-1200).dp))
    assertEquals(ListAnchor.HALF, s.anchorNear(520.dp, 0.dp))
  }

  @Test
  fun theHandleStepsThroughTheAnchorsInOrderOfWidth() {
    val s = LargeScreen.of(1280.dp, 800.dp)
    assertEquals(ListAnchor.FULL, s.anchorBeside(ListAnchor.COMPACT, wider = true))
    assertEquals(ListAnchor.FOLDED, s.anchorBeside(ListAnchor.COMPACT, wider = false))
    assertEquals(ListAnchor.FOLDED, s.anchorBeside(ListAnchor.FOLDED, wider = false))
    assertEquals(ListAnchor.HALF, s.anchorBeside(ListAnchor.HALF, wider = true))
  }

  @Test
  fun theDockLeavesThePanesAPhoneOnItsSide() {
    assertEquals(400.dp, dockHeight(1000.dp, 0.4f))
    assertEquals("never under its least height", 200.dp, dockHeight(1000.dp, 0.05f))
    assertEquals("never over what the panes need", 520.dp, dockHeight(1000.dp, 0.9f))
    assertEquals("on the fold", 300.dp, dockHeight(954.dp, 0.4f, toFold = 300.dp))
  }

  @Test
  fun theDockOpensLowerWhereThePanesWouldBeShort() {
    assertEquals(0.4f, dockFraction(1200.dp), 0.001f)
    assertEquals("a near-square foldable over a bar", 314.dp.value, (874.dp * dockFraction(874.dp)).value, 0.5f)
    assertEquals("never a negative share", 0f, dockFraction(500.dp), 0.001f)
  }

  @Test
  fun aLogDocksAndAShellDoesNot() {
    assertTrue(docks(LogsKey("media", "jellyfin-0")))
    assertTrue(docks(TalosLogKey(null, "cp-1", null)))
    assertFalse(docks(ShellKey("media", "jellyfin-0", "main", listOf("sh"))))
    assertTrue("both want the width", wantsWidth(ShellKey("media", "jellyfin-0", "main", listOf("sh"))) && wantsWidth(LogsKey("media", "jellyfin-0")))
    assertFalse(wantsWidth(ObjectKey("Pod", "media", "jellyfin-0")))
  }

  @Test
  fun whatThePersonDidToTheListHoldsBesideThatPageOnly() {
    val s = LargeScreen.of(1280.dp, 800.dp)
    val panes = PaneState()
    assertEquals(ListAnchor.COMPACT, panes.anchorFor(s, "logs", wantsWidth = true))
    panes.hold(s, "logs", wantsWidth = true, ListAnchor.FOLDED)
    assertEquals(ListAnchor.FOLDED, panes.anchorFor(s, "logs", wantsWidth = true))
    assertEquals("another page", ListAnchor.FULL, panes.anchorFor(s, "pod", wantsWidth = false))
    panes.hold(s, "logs", wantsWidth = true, ListAnchor.COMPACT)
    assertNull("back where it goes by itself, nothing is held", panes.held)
    panes.hold(s, "pod", wantsWidth = false, ListAnchor.HALF)
    assertEquals("an anchor the window no longer has", ListAnchor.FULL, panes.anchorFor(LargeScreen.of(933.dp, 704.dp, Fold(true, 466.dp, false)), "pod", wantsWidth = false))
  }

  @Test
  fun aRowOfANarrowedListKeepsItNarrow() {
    val s = LargeScreen.of(1280.dp, 800.dp)
    val panes = PaneState()
    val pod = ObjectKey("Pod", "media", "jellyfin-0")
    panes.anchor = ListAnchor.COMPACT
    panes.keepNarrowFor(pod)
    assertEquals(ListAnchor.COMPACT, panes.anchorFor(s, pod.toString(), wantsWidth = false))
    val other = PaneState()
    other.keepNarrowFor(pod)
    assertEquals("a full list stays full", ListAnchor.FULL, other.anchorFor(s, pod.toString(), wantsWidth = false))
  }

  @Test
  fun eachTabNamesItsOwnPageAtRest() {
    assertEquals("tab:ORBIT", PaneState.restSlot(Tabs, TopLevel.ORBIT))
    assertEquals(AlertsKey.toString(), PaneState.restSlot(AlertsKey, TopLevel.NOW))
  }

  @Test
  fun theDockHandleKeepsClearOfAFlatFoldAndStartsWithTheDockInABook() {
    val flat = LargeScreen.of(859.dp, 1100.dp, Fold(vertical = true, at = 430.dp, halfOpened = false))
    assertEquals(502.dp, flat.dockHandleStart(pastFold = false))
    val book = LargeScreen.of(859.dp, 1100.dp, Fold(vertical = true, at = 430.dp, halfOpened = true))
    assertTrue(book.foldHalfOpened)
    assertEquals("under the right pane, past the fold already", 0.dp, book.dockHandleStart(pastFold = true))
    assertEquals("no fold", 0.dp, LargeScreen.of(800.dp, 1280.dp).dockHandleStart(pastFold = false))
  }

  @Test
  fun aHingeThatHidesABandKeepsThePanesClearOfIt() {
    val s = LargeScreen.of(1000.dp, 700.dp, Fold(vertical = true, at = 480.dp, halfOpened = false, gap = 40.dp))
    assertEquals("the list ends where the hinge starts", 400.dp, s.foldAt)
    assertEquals(40.dp, s.foldGap)
    assertEquals(0.dp, LargeScreen.of(1000.dp, 700.dp).foldGap)
    assertNull("too little past the hinge", LargeScreen.of(1000.dp, 700.dp, Fold(vertical = true, at = 600.dp, halfOpened = false, gap = 60.dp)).foldAt)
  }

  @Test
  fun aFoldInARightToLeftWindowIsMeasuredFromTheRight() {
    val s = LargeScreen.of(1100.dp, 700.dp, Fold(vertical = true, at = 600.dp, halfOpened = false), rtl = true)
    assertEquals("from the rail on the right", 420.dp, s.foldAt)
    assertEquals(520.dp, LargeScreen.of(1100.dp, 700.dp, Fold(vertical = true, at = 600.dp, halfOpened = false)).foldAt)
  }

  @Test
  fun theBoundariesHoldExactly() {
    assertTrue("480 dp of height holds two panes", LargeScreen.of(1000.dp, 480.dp).twoPanes)
    assertFalse(LargeScreen.of(1000.dp, 479.dp).twoPanes)
    assertEquals("a phone's width left of the fold", 360.dp, LargeScreen.of(760.dp, 700.dp, Fold(vertical = true, at = 360.dp, halfOpened = false)).foldAt)
    assertEquals("a phone's width right of it", 400.dp, LargeScreen.of(760.dp, 700.dp, Fold(vertical = true, at = 400.dp, halfOpened = false)).foldAt)
    assertNull(LargeScreen.of(760.dp, 700.dp, Fold(vertical = true, at = 359.dp, halfOpened = false)).foldAt)
    assertNull(LargeScreen.of(760.dp, 700.dp, Fold(vertical = true, at = 401.dp, halfOpened = false)).foldAt)
  }

  @Test
  fun aDragStopsWhereTheDockDoes() {
    assertEquals("the panes keep 480 dp of 1200", 720.dp, dockDragged(700.dp, (-300).dp, 1200.dp))
    assertEquals("dragged back from the top, it moves at once", 620.dp, dockDragged(dockDragged(700.dp, (-300).dp, 1200.dp), 100.dp, 1200.dp))
    assertEquals("down to its strip, which a let go under 160 dp makes", 48.dp, dockDragged(200.dp, 400.dp, 1200.dp))
  }

  @Test
  fun aShortPaneAreaGivesTheDockItsLeastHeight() {
    assertEquals("under 680 dp nothing leaves the panes 480", 200.dp, dockHeight(600.dp, 0.4f))
    assertEquals(200.dp, dockHeight(680.dp, 0.9f))
    assertEquals(220.dp, dockHeight(700.dp, 0.9f))
  }

  @Test
  fun whatThePersonDidToThePanesOutlivesTheProcess() {
    val panes = PaneState(held = "logs" to ListAnchor.FOLDED, dockFraction = 0.3f, dockStrip = true, dockExpanded = false, dockLog = "log-a")
    val saved = with(PaneState.Saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(panes) }!!
    val back = PaneState.Saver.restore(saved)!!
    assertEquals("logs" to ListAnchor.FOLDED, back.held)
    assertEquals(0.3f, back.dockFraction!!, 0.0001f)
    assertTrue(back.dockStrip)
    assertFalse(back.dockExpanded)
    back.dockShows("log-a")
    assertTrue("the same log after a restart stays a strip", back.dockStrip)
    val fresh = PaneState.Saver.restore(with(PaneState.Saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(PaneState()) }!!)!!
    assertNull(fresh.held)
    assertNull("opens at its own height until dragged", fresh.dockFraction)
  }

  @Test
  fun anotherLogOpensDocked() {
    val panes = PaneState()
    panes.dockShows("log-a")
    panes.dockStrip = true
    panes.dockShows("log-a")
    assertTrue("a resize keeps the strip", panes.dockStrip)
    panes.dockShows("log-b")
    assertFalse("log B replaced log A in one change", panes.dockStrip)
    panes.dockExpanded = true
    panes.dockShows(null)
    assertFalse("closed, the next one opens docked", panes.dockExpanded)
  }

  @Test
  fun theHandleTakesAGutterOfThePageWhereItIsNotOnTheDivider() {
    val fold = LargeScreen.of(841.dp, 701.dp, Fold(vertical = true, at = 420.dp, halfOpened = false))
    assertEquals("past a fold", 48.dp, handleGutter(fold, ListAnchor.FULL))
    assertEquals("beside a log, on the divider", 0.dp, handleGutter(fold, ListAnchor.COMPACT))
    assertEquals("at the edge of a folded list", 48.dp, handleGutter(fold, ListAnchor.FOLDED))
    val hinge = LargeScreen.of(1000.dp, 800.dp, Fold(vertical = true, at = 480.dp, halfOpened = false, gap = 40.dp))
    assertEquals("past the hinge, then the handle", 88.dp, handleGutter(hinge, ListAnchor.FULL))
    assertEquals("a tablet", 0.dp, handleGutter(LargeScreen.of(1280.dp, 800.dp), ListAnchor.FULL))
  }

  @Test
  fun aFoldTooLowForTheDockLeavesItToItsShare() {
    assertEquals("a dock from the fold to the foot", 400.dp, dockToFold(area = 1200.dp, fold = 800.dp, gap = 0.dp))
    assertEquals("past a hinge, still its least height", 230.dp, dockToFold(area = 1030.dp, fold = 800.dp, gap = 30.dp))
    assertNull("the navigation bar took what the hinge leaves", dockToFold(area = 1020.dp, fold = 800.dp, gap = 30.dp))
    assertNull("no fold", dockToFold(area = 1200.dp, fold = null, gap = 0.dp))
  }

  @Test
  fun theFoldASheetKeepsClearOfIsCountedFromTheWindowsEdge() {
    assertEquals("a bar window", 420.dp to 420.dp, LargeScreen.of(840.dp, 700.dp, Fold(vertical = true, at = 420.dp, halfOpened = false)).foldSpan)
    assertEquals("beside a rail, past a hinge", 550.dp to 580.dp, LargeScreen.of(1130.dp, 800.dp, Fold(vertical = true, at = 550.dp, halfOpened = true, gap = 30.dp)).foldSpan)
    assertNull("no fold", LargeScreen.of(1280.dp, 800.dp).foldSpan)
  }
}
