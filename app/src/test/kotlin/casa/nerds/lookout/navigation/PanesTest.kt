package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.integrations.Helm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanesTest {

  private val pod = ObjectKey("Pod", "media", "jellyfin-0")
  private val deployment = ObjectKey("Deployment", "media", "jellyfin")
  private val machine = MachineKey(null, "worker-1")

  private fun panes(vararg stack: NavKey) = twoPanes(stack.toList(), ::paneOf)

  @Test
  fun listsAreThePagesThatPickWhatToOpen() {
    for (key in listOf(Tabs, SearchKey("kind:Pod"), AlertsKey, SilencedAlertsKey, AlertLinkKey("f"), SilencesKey, ArgoAppsKey, HelmReleasesKey, SettingsKey, TalosTypesKey(null, "cp-1"), TalosResourcesKey(null, "cp-1", "Members.cluster.talos.dev"), TalosFleetTypesKey, TalosFleetKey("Members.cluster.talos.dev"), TalosFilesKey(null, "cp-1", "/etc"), KindKey("Certificate", "cert-manager.io"))) {
      assertEquals(key.toString(), Pane.LIST, paneOf(key))
    }
  }

  @Test
  fun objectsMachinesAndTheirPagesAreDetails() {
    for (key in listOf(pod, machine, AlertKey("f"), SilenceKey("s"), ObjectKey("Application", "argocd", "home", "argoproj.io"), HelmReleaseKey("media", "immich"), CephKey, ObjectKey("CephBlockPool", "rook-ceph", "fast", "ceph.rook.io"), EtcdKey(null), TalosResourceKey(null, "cp-1", "Members.cluster.talos.dev", "cp-1"), ClusterKey("demo"), TalosKey, LicensesKey)) {
      assertEquals(key.toString(), Pane.DETAIL, paneOf(key))
    }
  }

  @Test
  fun anObjectTakesThePaneOfTheScreenItOpensOn() {
    assertEquals(Pane.LIST, paneOf(ObjectKey("Release", null, "shop", "helm.sh")))
    assertEquals(Pane.DETAIL, paneOf(ObjectKey("VMAlertmanager", "monitoring", "main", "operator.victoriametrics.com")))
    assertEquals(Pane.DETAIL, paneOf(ObjectKey("Application", "argocd", "home", "argoproj.io")))
  }

  @Test
  fun logsAndTerminalsTakeTheWholeWindow() {
    assertEquals(Pane.FULL, paneOf(LogsKey("media", "jellyfin-0")))
    assertEquals(Pane.FULL, paneOf(ShellKey("media", "jellyfin-0", "app", listOf("sh"))))
    assertEquals(Pane.FULL, paneOf(TalosLogKey(null, "cp-1", "kubelet")))
  }

  // The page of a pod whose image is refused reads its pull Secrets: not when the layout opened it.
  @Test
  fun aPageNobodyTappedIsToldApart() {
    assertTrue(openedByTap(PaneInfo(large = true), reopened = false))
    assertFalse("at rest beside a list", openedByTap(PaneInfo(large = true, atRest = true), reopened = false))
    assertFalse("the first screen after an update", openedByTap(PaneInfo(), reopened = true))
  }

  @Test
  fun theTabsAloneHoldTheListPaneWithNothingOpen() {
    assertEquals(TwoPanes(list = 0, detail = null), panes(Tabs))
  }

  @Test
  fun whatATabOpensShowsBesideIt() {
    assertEquals(TwoPanes(0, 1), panes(Tabs, pod))
    assertEquals(TwoPanes(0, 1), panes(Tabs, AlertsKey))
  }

  @Test
  fun theListStaysWhileTheRightPaneGoesDeeper() {
    assertEquals(TwoPanes(0, 2), panes(Tabs, deployment, pod))
    assertEquals(TwoPanes(0, 3), panes(Tabs, machine, EtcdKey(null), pod))
  }

  @Test
  fun aListOpenedOnTheRightTakesTheLeftOnceItOpensSomething() {
    assertEquals(TwoPanes(1, 2), panes(Tabs, AlertsKey, AlertKey("f")))
    assertEquals(TwoPanes(3, 4), panes(Tabs, machine, TalosTypesKey(null, "worker-1"), TalosResourcesKey(null, "worker-1", "T"), TalosResourceKey(null, "worker-1", "T", "id")))
  }

  @Test
  fun logsAndTerminalsShowAlone() {
    assertNull(panes(Tabs, pod, LogsKey("media", "jellyfin-0")))
    assertNull(panes(Tabs, pod, ShellKey("media", "jellyfin-0", "app", listOf("sh"))))
  }

  @Test
  fun aScreenIsNeverShownTwiceSideBySide() {
    val search = SearchKey("jellyfin")
    assertEquals(TwoPanes(3, null), panes(Tabs, search, pod, search))
  }

  @Test
  fun aDetailWithNoListUnderItShowsAlone() {
    assertNull(panes(pod))
  }

  @Test
  fun backPopsTheRightPaneFirst() {
    val stack = mutableListOf<NavKey>(Tabs, deployment, pod)
    stack.closeFrom(pod)
    assertEquals(listOf(Tabs, deployment), stack)
    assertEquals(TwoPanes(0, 1), twoPanes(stack, ::paneOf))
    stack.closeFrom(deployment)
    assertEquals(listOf<NavKey>(Tabs), stack)
  }

  @Test
  fun theLeftPanesBackClosesItWithWhatItOpened() {
    val stack = mutableListOf(Tabs, AlertsKey, AlertKey("f"))
    stack.closeFrom(AlertsKey)
    assertEquals(listOf<NavKey>(Tabs), stack)
  }

  @Test
  fun theRootIsNeverClosed() {
    val stack = mutableListOf<NavKey>(Tabs)
    stack.closeFrom(Tabs)
    assertEquals(listOf<NavKey>(Tabs), stack)
    stack.closeFrom(pod)
    assertEquals(listOf<NavKey>(Tabs), stack)
  }

  @Test
  fun theListReplacesWhatTheRightPaneShows() {
    val stack = mutableListOf<NavKey>(Tabs, deployment, pod)
    stack.openFrom(Tabs, machine)
    assertEquals(listOf(Tabs, machine), stack)
  }

  @Test
  fun theRightPaneOpensOverItself() {
    val stack = mutableListOf<NavKey>(Tabs, deployment)
    stack.openFrom(deployment, pod)
    assertEquals(listOf(Tabs, deployment, pod), stack)
  }

  @Test
  fun anOwnerNoLongerOnTheStackPushes() {
    val stack = mutableListOf<NavKey>(Tabs, deployment)
    stack.openFrom(machine, pod)
    assertEquals(listOf(Tabs, deployment, pod), stack)
  }

  private val logs = LogsKey("media", "jellyfin-0")
  private val shell = ShellKey("media", "jellyfin-0", "main", listOf("sh"))

  private fun large(wide: WidePlace, vararg stack: NavKey) = largePanes(stack.toList(), ::paneOf, ::docks, wide)

  @Test
  fun inAWideWindowALogTakesTheRightPane() {
    assertEquals(TwoPanes(list = 0, detail = 2), large(WidePlace.BESIDE, Tabs, pod, logs))
    assertEquals(TwoPanes(list = 0, detail = 1), large(WidePlace.BESIDE, Tabs, logs))
  }

  @Test
  fun inATallWindowALogDocksUnderThePanesItWasOpenedFrom() {
    assertEquals(TwoPanes(list = 0, detail = 1, dock = 2), large(WidePlace.DOCK, Tabs, pod, logs))
    assertEquals("the list alone over the dock", TwoPanes(list = 0, detail = null, dock = 1), large(WidePlace.DOCK, Tabs, logs))
    assertEquals(TwoPanes(list = 1, detail = 2, dock = 3), large(WidePlace.DOCK, Tabs, AlertsKey, AlertKey("f"), logs))
  }

  @Test
  fun aShellNeverDocks() {
    assertEquals(TwoPanes(list = 0, detail = 2), large(WidePlace.DOCK, Tabs, pod, shell))
    assertEquals("over a docked log's page it takes the right pane, the log stays docked", TwoPanes(list = 0, detail = 2, dock = 3), large(WidePlace.DOCK, Tabs, pod, shell, logs))
  }

  @Test
  fun onlyTheLogAtTheTopIsDocked() {
    assertEquals(TwoPanes(list = 0, detail = 2), large(WidePlace.DOCK, Tabs, logs, pod))
  }

  private fun pop(wide: WidePlace, vararg stack: NavKey) = panePop(stack.toList(), ::paneOf, ::docks, wide)

  @Test
  fun backInTheRightPaneLeavesTheList() {
    assertEquals("the page under in the right pane", PanePop.Detail(1), pop(WidePlace.BESIDE, Tabs, deployment, pod))
    assertEquals("the list's page at rest", PanePop.Detail(null), pop(WidePlace.BESIDE, Tabs, pod))
    assertEquals("a log beside a compact list", PanePop.Detail(1), pop(WidePlace.BESIDE, Tabs, pod, logs))
    assertEquals("a shell in the right pane", PanePop.Detail(1), pop(WidePlace.DOCK, Tabs, pod, shell))
    assertEquals("a list opened beside the tabs", PanePop.Detail(null), pop(WidePlace.BESIDE, Tabs, AlertsKey))
  }

  @Test
  fun backFromTheDockClosesIt() {
    assertEquals(PanePop.Dock, pop(WidePlace.DOCK, Tabs, pod, logs))
    assertEquals(PanePop.Dock, pop(WidePlace.DOCK, Tabs, logs))
  }

  @Test
  fun backThatChangesTheListIsAPageTurn() {
    assertNull("Alerts goes back to the right pane", pop(WidePlace.BESIDE, Tabs, AlertsKey, AlertKey("f")))
    assertNull("the tabs alone", pop(WidePlace.BESIDE, Tabs))
    assertNull("a log under a docked log", pop(WidePlace.DOCK, Tabs, pod, logs, LogsKey("media", "jellyfin-1")))
  }

  @Test
  fun thePanesChangeUnderTheDock() {
    val stack = mutableListOf<NavKey>(Tabs, deployment, logs)
    stack.underDock(docked = true) { openFrom(Tabs, machine) }
    assertEquals("another row of the list", listOf(Tabs, machine, logs), stack)
    stack.underDock(docked = true) { closeFrom(machine) }
    assertEquals("the arrow of the page", listOf(Tabs, logs), stack)
    stack.underDock(docked = true) { while (size > 1) removeAt(lastIndex) }
    assertEquals("a tab of the rail", listOf(Tabs, logs), stack)
  }

  @Test
  fun anotherLogTakesTheDock() {
    val other = LogsKey("media", "immich-0")
    val stack = mutableListOf<NavKey>(Tabs, deployment, logs)
    stack.underDock(docked = true) { openFrom(deployment, other) }
    assertEquals(listOf(Tabs, deployment, other), stack)
  }

  @Test
  fun withoutADockTheStackChangesAsItIs() {
    val stack = mutableListOf<NavKey>(Tabs, deployment, logs)
    stack.underDock(docked = false) { openFrom(Tabs, machine) }
    assertEquals(listOf(Tabs, machine), stack)
  }

  @Test
  fun aPageOpensOnceOverTheTop() {
    val stack = mutableListOf<NavKey>(Tabs, deployment)
    stack.openOnTop(deployment)
    assertEquals(listOf(Tabs, deployment), stack)
    stack.openOnTop(pod)
    assertEquals(listOf(Tabs, deployment, pod), stack)
  }

  @Test
  fun aLinkOfADockedLogOverNothingOpenOpensUnderIt() {
    val stack = mutableListOf<NavKey>(Tabs, logs)
    stack.openInPanes(logs, deployment, docked = true, atRest = false)
    assertEquals("the log stays once, at the top", listOf(Tabs, deployment, logs), stack)
  }

  @Test
  fun aLinkOfADockedLogReplacesNothingUnderIt() {
    val stack = mutableListOf<NavKey>(Tabs, pod, logs)
    stack.openInPanes(logs, deployment, docked = true, atRest = false)
    assertEquals(listOf(Tabs, pod, deployment, logs), stack)
  }

  @Test
  fun thePageAtRestIsOpenedForGoodUnderWhatItOpens() {
    val stack = mutableListOf<NavKey>(Tabs)
    stack.openInPanes(deployment, pod, docked = false, atRest = true)
    assertEquals(listOf(Tabs, deployment, pod), stack)
  }

  @Test
  fun aListAtRestMovesLeftOnceItOpensSomething() {
    val alert = AlertKey("f00")
    val stack = mutableListOf<NavKey>(Tabs)
    stack.openInPanes(AlertsKey, alert, docked = false, atRest = true)
    assertEquals(listOf(Tabs, AlertsKey, alert), stack)
    assertEquals(TwoPanes(list = 1, detail = 2), panes(*stack.toTypedArray()))
  }

  @Test
  fun aPageAtRestUnderADockKeepsTheDockOnTop() {
    val stack = mutableListOf<NavKey>(Tabs, logs)
    stack.openInPanes(deployment, pod, docked = true, atRest = true)
    assertEquals(listOf(Tabs, deployment, pod, logs), stack)
  }

  @Test
  fun aRowOfTheListOnTheLeftReplacesThePageBesideIt() {
    val stack = mutableListOf<NavKey>(Tabs, deployment, pod)
    stack.openInPanes(Tabs, machine, docked = false, atRest = false)
    assertEquals(listOf(Tabs, machine), stack)
  }

  @Test
  fun aPageAlreadyGoneOpensOverTheTop() {
    val stack = mutableListOf<NavKey>(Tabs, machine)
    stack.openInPanes(deployment, pod, docked = false, atRest = false)
    assertEquals(listOf(Tabs, machine, pod), stack)
  }

  @Test
  fun onlyTheTabsStandAloneOnTheLeft() {
    val lists = listOf(SearchKey("web"), AlertsKey, SilencesKey, ArgoAppsKey, HelmReleasesKey, SettingsKey, TalosFleetTypesKey)
    for (wide in WidePlace.entries.filter { it != WidePlace.ALONE }) {
      assertEquals(TwoPanes(list = 0, detail = null), large(wide, Tabs))
      for (list in lists) assertEquals("$list, $wide", TwoPanes(list = 0, detail = 1), large(wide, Tabs, list))
      for (list in lists) assertEquals("$list under a dock, $wide", if (wide == WidePlace.DOCK) TwoPanes(list = 0, detail = 1, dock = 2) else null, large(wide, Tabs, list, logs).takeIf { wide == WidePlace.DOCK })
    }
  }

  @Test
  fun anotherClusterClosesThePagesThatReadTheOne() {
    val stack = mutableListOf<NavKey>(Tabs, deployment, pod, logs)
    stack.closeClusterPages()
    assertEquals(listOf<NavKey>(Tabs), stack)
    val settings = mutableListOf(Tabs, SettingsKey, ClusterKey("b"))
    settings.closeClusterPages()
    assertEquals("Settings and the clusters' pages stay", listOf(Tabs, SettingsKey, ClusterKey("b")), settings)
  }

  @Test
  fun aSwitchLeavesThePagesOpenUnlessALinkOpenedThem() {
    assertTrue(leavesPages(last = "a/lab", now = "b/home", linked = null))
    assertTrue("the cluster in use was removed", leavesPages(last = "a/lab", now = null, linked = null))
    assertFalse("the first cluster in use", leavesPages(last = null, now = "a/lab", linked = null))
    assertFalse(leavesPages(last = "a/lab", now = "a/lab", linked = null))
    assertFalse("the pages are of the cluster the link names", leavesPages(last = "a/lab", now = "b/home", linked = "b/home"))
  }

  @Test
  fun thePageAtRestKeepsItsPlaceWhileItIsARow() {
    val other = ObjectKey("Deployment", "media", "immich")
    assertEquals("the first row", deployment, restPick(null, listOf(deployment, other)))
    assertEquals("kept while it is a row", other, restPick(other, listOf(deployment, other)))
    assertEquals("gone: the first row", deployment, restPick(pod, listOf(deployment, other)))
    assertEquals("nothing to show", null, restPick(pod, emptyList()))
    val secret = ObjectKey("Secret", "media", "tls")
    assertEquals("a Secret is never read without a tap", deployment, restPick(null, listOf(secret, deployment)))
    assertEquals("nor an Ingress, whose page reads those of its certificates", deployment, restPick(null, listOf(ObjectKey("Ingress", "media", "web"), deployment)))
    assertEquals("nor a Gateway, for the same reason", deployment, restPick(null, listOf(ObjectKey("Gateway", "edge", "main", "gateway.networking.k8s.io"), deployment)))
    assertEquals("nor a Helm release, whose page reads its Secret", deployment, restPick(null, listOf(HelmReleaseKey("shop", "web"), deployment)))
    val found = ObjectKey(Helm.KIND, "shop", "web", Helm.GROUP)
    assertEquals("nor one found by Search, which opens the same page", deployment, restPick(null, listOf(found, deployment)))
    assertEquals("a release shown is not kept", deployment, restPick(HelmReleaseKey("shop", "web"), listOf(HelmReleaseKey("shop", "web"), deployment)))
    assertFalse("the list of releases reads their labels only", readsSecret(ObjectKey(Helm.KIND, null, "web", Helm.GROUP)))
    assertEquals("a custom kind called Release is shown", ObjectKey("Release", "shop", "web", "example.com"), restPick(null, listOf(ObjectKey("Release", "shop", "web", "example.com"))))
  }

  @Test
  fun eachClusterHasItsOwnPagesAtRest() {
    val panes = PaneState()
    val offers = panes.offers("tab:NOW")
    offers.offer("a", deployment)
    offers.offer("b", pod)
    panes.cluster = "a"
    assertEquals(deployment, panes.resting("tab:NOW"))
    panes.cluster = "b"
    assertEquals(pod, panes.resting("tab:NOW"))
    assertEquals(pod, offers.shown("b"))
    offers.offer("b", null)
    assertNull(panes.resting("tab:NOW"))
  }

  @Test
  fun aLogOrAShellMarksTheRowOfWhatItIsAbout() {
    assertEquals(pod, subjectOf(logs))
    assertEquals(deployment, subjectOf(LogsKey("media", "jellyfin", kind = "Deployment")))
    assertEquals(pod, subjectOf(ShellKey("media", "jellyfin-0", "main", listOf("sh"))))
    assertEquals(MachineKey("10.0.0.5", "worker-1"), subjectOf(TalosLogKey("10.0.0.5", "worker-1", "kubelet")))
    assertNull(subjectOf(deployment))
  }

  @Test
  fun aRowATabOrSettingsThatWouldCloseAShellIsToldApart() {
    val stack = listOf(Tabs, pod, shell)
    assertEquals("a row of the list beside it", shell, stack.shellClosedBy { openInPanes(Tabs, deployment, docked = false, atRest = false) })
    assertEquals("a tab", shell, stack.shellClosedBy { underDock(false) { while (size > 1) removeAt(lastIndex) } })
    assertEquals("Settings", shell, stack.shellClosedBy { underDock(false) { openFrom(Tabs, SettingsKey) } })
    assertNull("no shell open", listOf(Tabs, pod).shellClosedBy { openInPanes(Tabs, deployment, docked = false, atRest = false) })
    assertNull("a page over the shell keeps it", stack.shellClosedBy { add(deployment) })
  }

  @Test
  fun onlyAShellThatCanStillRunOrANodeShellAsksBeforeClosing() {
    val open = ShellPlace("kind", ExecTarget("media", "jellyfin-0", "main"))
    assertTrue("its window is open", shell.asksBeforeClosing(open, "kind"))
    assertTrue("a debug container beside it", shell.asksBeforeClosing(open.copy(target = open.target.copy(container = "debug-1")), "kind"))
    assertFalse("its window closed", shell.asksBeforeClosing(null, "kind"))
    assertFalse("the window of another pod", shell.asksBeforeClosing(open.copy(target = ExecTarget("media", "other-0", "main")), "kind"))
    assertFalse("the same pod in another cluster", shell.asksBeforeClosing(open, "other"))
    val node = ShellKey("kube-system", "node-shell-x1", "shell", listOf("sh"), node = "worker-1")
    assertTrue("a node shell keeps its pod: always", node.asksBeforeClosing(null, "kind"))
  }

  @Test
  fun aLinkAsksBeforeItClosesAShellThatCanStillRun() {
    val open = ShellPlace("kind", ExecTarget("media", "jellyfin-0", "main"))
    assertEquals(shell, listOf(Tabs, pod, shell).shellToLeave(open, "kind"))
    assertEquals("under another page too", shell, listOf(Tabs, shell, deployment).shellToLeave(open, "kind"))
    assertNull("its window closed", listOf(Tabs, pod, shell).shellToLeave(null, "kind"))
    assertNull("no shell open", listOf(Tabs, pod).shellToLeave(open, "kind"))
  }

}
