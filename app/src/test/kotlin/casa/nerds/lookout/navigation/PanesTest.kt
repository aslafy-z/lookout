package casa.nerds.lookout.navigation

import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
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
    for (key in listOf(Tabs, SearchKey("kind:Pod"), AlertsKey, AlertLinkKey("f"), SilencesKey, ArgoAppsKey, HelmReleasesKey, SettingsKey, TalosTypesKey(null, "cp-1"), TalosResourcesKey(null, "cp-1", "Members.cluster.talos.dev"), TalosFleetTypesKey, TalosFleetKey("Members.cluster.talos.dev"), TalosFilesKey(null, "cp-1", "/etc"))) {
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
    assertEquals(Pane.LIST, paneOf(ObjectKey("ApplicationSet", "argocd", "apps", "argoproj.io")))
    assertEquals(Pane.DETAIL, paneOf(ObjectKey("VMAlertmanager", "monitoring", "main", "operator.victoriametrics.com")))
    assertEquals(Pane.DETAIL, paneOf(ObjectKey("Application", "argocd", "home", "argoproj.io")))
  }

  @Test
  fun logsAndTerminalsTakeTheWholeWindow() {
    assertEquals(Pane.FULL, paneOf(LogsKey("media", "jellyfin-0")))
    assertEquals(Pane.FULL, paneOf(ShellKey("media", "jellyfin-0", "app", listOf("sh"))))
    assertEquals(Pane.FULL, paneOf(TalosLogKey(null, "cp-1", "kubelet")))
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

  @Test
  fun twoPanesNeedTwoPhoneWidthsAndMoreThanAPhoneOnItsSide() {
    assertFalse("phone", hasRoomForTwoPanes(412.dp, 830.dp))
    assertFalse("phone on its side", hasRoomForTwoPanes(835.dp, 412.dp))
    assertTrue("tablet, portrait, beside a rail", hasRoomForTwoPanes(720.dp, 1200.dp))
    assertTrue("tablet, landscape", hasRoomForTwoPanes(1200.dp, 800.dp))
    assertTrue("unfolded foldable", hasRoomForTwoPanes(761.dp, 673.dp))
  }

  @Test
  fun theListPaneIsAPhoneWideAtMostHalfTheRoom() {
    assertEquals(360.dp, listPaneWidth(720.dp))
    assertEquals(412.dp, listPaneWidth(1200.dp))
  }
}
