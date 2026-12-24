package casa.nerds.lookout.navigation

import casa.nerds.lookout.integrations.VeleroFile
import casa.nerds.lookout.text.MainSources
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastViewTest {
  private val deployment = ObjectKey("Deployment", "shop", "web")
  private val pod = ObjectKey("Pod", "shop", "web-7d9c-abcde")
  private val log = LogsKey("shop", "web-7d9c-abcde", container = "app")
  private val panes = PanesShown(heldPage = pod.toString(), heldAnchor = ListAnchor.COMPACT.name, dockFraction = 0.4f, dockStrip = true, dockLog = log.toString())
  private val view = ShownView("cluster-a", TopLevel.SEARCH, listOf(Tabs, deployment, pod, log), panes)

  private val before = 1_000L
  private val after = 2_000L
  private val savedAt = 1_800_000_000_000L

  private fun reopen(text: String?, now: Long = savedAt + 5_000, installedAt: Long = after) = ViewFile.restore(text, installedAt, now)

  @Test
  fun anUpdateReopensTheViewAsItWasLeft() {
    assertEquals(view, reopen(ViewFile.text(view, before, savedAt)))
  }

  @Test
  fun everyScreenThatReopensReadsBack() {
    val stack =
      listOf(
        Tabs, SettingsKey, LicensesKey, ClusterKey("c"), TalosKey, ObjectKey("CephBlockPool", "rook", "pool", "ceph.rook.io"), LogsKey("ns", "web", kind = "Deployment", history = true),
        SearchKey("web"), AlertsKey, SilencedAlertsKey, AlertKey("f1"), SilencesKey, SilenceKey("s"), ArgoAppsKey, HelmReleasesKey, CephKey,
        MachineKey(null, "n1"), TalosFilesKey("10.0.0.1", "n1", "/var/log"), TalosLogKey(null, "n1", "kubelet"), EtcdKey(null), TalosTypesKey(null, "n1"),
        TalosResourcesKey(null, "n1", "Members.cluster.talos.dev"), TalosResourceKey(null, "n1", "Members.cluster.talos.dev", "m1"), TalosFleetTypesKey, TalosFleetKey("t", "f"), KindKey("Certificate", "cert-manager.io"),
      )
    val many = view.copy(stack = stack)
    assertEquals(many, reopen(ViewFile.text(many, before, savedAt)))
  }

  @Test
  fun aStartWithoutAnUpdateBeginsOnTheTabs() {
    assertNull(reopen(ViewFile.text(view, after, savedAt)))
  }

  @Test
  fun aViewOlderThanTheBoundBeginsOnTheTabs() {
    val text = ViewFile.text(view, before, savedAt)
    assertEquals(view, reopen(text, now = savedAt + LastView.MAX_AGE_MS))
    assertNull(reopen(text, now = savedAt + LastView.MAX_AGE_MS + 1))
    // A clock set back puts the view in the future: its age is not known.
    assertNull(reopen(text, now = savedAt - 1))
  }

  @Test
  fun aScreenThisBuildNoLongerHasEndsTheStackBeforeIt() {
    val text = ViewFile.text(view, before, savedAt)!!.replace("\"casa.nerds.lookout.navigation.ObjectKey\",\"kind\":\"Pod\"", "\"casa.nerds.lookout.navigation.GoneKey\",\"kind\":\"Pod\"")
    assertEquals(listOf(Tabs, deployment), reopen(text)?.stack)
  }

  @Test
  fun aScreenWhoseNamesNoLongerReadEndsTheStackBeforeIt() {
    // A build where a log needs a field this one did not write.
    val text = ViewFile.text(view, before, savedAt)!!.replace("\"namespace\":\"shop\",\"name\":\"web-7d9c-abcde\",\"container\"", "\"name\":\"web-7d9c-abcde\",\"container\"")
    assertEquals(listOf(Tabs, deployment, pod), reopen(text)?.stack)
  }

  @Test
  fun sessionsWritesAndSecretsAreNotReopened() {
    val shell = ShellKey("shop", "web-7d9c-abcde", "app", listOf("sh"))
    val velero = VeleroFileKey(VeleroFile("velero", "nightly", "Backup", "BackupLog"))
    val secret = ObjectKey("Secret", "shop", "web-tls")
    for (stop in listOf(shell, velero, secret)) {
      val text = ViewFile.text(view.copy(stack = listOf(Tabs, deployment, stop, pod)), before, savedAt)
      assertEquals(listOf(Tabs, deployment), reopen(text)?.stack)
    }
    // A kind of another group named Secret is no Secret.
    val other = ObjectKey("Secret", "shop", "db", "example.com")
    assertEquals(listOf(Tabs, other), reopen(ViewFile.text(view.copy(stack = listOf(Tabs, other)), before, savedAt))?.stack)
  }

  @Test
  fun aHelmReleaseIsNotReopened() {
    // Its page reads the release's Secret.
    val text = ViewFile.text(view.copy(stack = listOf(Tabs, HelmReleasesKey, HelmReleaseKey("shop", "web"))), before, savedAt)
    assertEquals(listOf(Tabs, HelmReleasesKey), reopen(text)?.stack)
    // Search, Now and an object's links open it by its object key, on the same page.
    val byObject = ViewFile.text(view.copy(stack = listOf(Tabs, deployment, ObjectKey("Release", "shop", "web", "helm.sh"))), before, savedAt)
    assertEquals(listOf(Tabs, deployment), reopen(byObject)?.stack)
  }

  @Test
  fun anAlertLinkReopensAsTheAlertList() {
    // The list a link opens pushes its alert once read: reopened as such, Back from the alert would push it again.
    val alert = AlertKey("f1")
    val text = ViewFile.text(view.copy(stack = listOf(Tabs, AlertLinkKey("f1"), alert)), before, savedAt)
    assertEquals(listOf(Tabs, AlertsKey, alert), reopen(text)?.stack)
  }

  @Test
  fun whatDoesNotReadBeginsOnTheTabs() {
    assertNull(reopen(null))
    assertNull(reopen(""))
    assertNull(reopen("{not json"))
    assertNull(reopen(ViewFile.text(view.copy(stack = listOf(deployment)), before, savedAt)))
    assertNull(ViewFile.text(view.copy(cluster = null), before, savedAt))
  }

  @Test
  fun aTabOrAnAnchorThisBuildDoesNotHaveFallsBack() {
    val text = ViewFile.text(view, before, savedAt)!!.replace("\"SEARCH\"", "\"GONE\"").replace("\"COMPACT\"", "\"GONE\"")
    val reopened = reopen(text)!!
    assertEquals(TopLevel.NOW, reopened.tab)
    assertNull(reopened.panes.state().held)
    assertEquals(0.4f, reopened.panes.state().dockFraction)
  }

  @Test
  fun theViewIsTakenOncePerProcess() {
    val dir = Files.createTempDirectory("lastview").toFile()
    val file = File(dir, LastView.FILE)
    file.writeText(ViewFile.text(view, before, savedAt)!!)
    val scope = CoroutineScope(Job())
    try {
      val lastView = LastView(file, { after }, { savedAt + 5_000 }, scope)
      assertEquals(view, lastView.take())
      assertFalse(file.exists())
      file.writeText(ViewFile.text(view, before, savedAt)!!)
      assertNull(lastView.take())
    } finally {
      scope.cancel()
      dir.deleteRecursively()
    }
  }

  @Test
  fun aPageReopenedIsToldSoOnceAndOthersNever() {
    val dir = Files.createTempDirectory("lastview").toFile()
    val file = File(dir, LastView.FILE)
    file.writeText(ViewFile.text(view, before, savedAt)!!)
    val scope = CoroutineScope(Job())
    try {
      val lastView = LastView(file, { after }, { savedAt + 5_000 }, scope)
      assertFalse(lastView.reopens(pod))
      val reopened = lastView.take()!!.stack
      // The same page opened by the person asks as it opens, even before the reopened one was drawn.
      assertFalse(lastView.reopens(pod))
      assertTrue(lastView.reopens(reopened[2]))
      assertFalse(lastView.reopens(reopened[2]))
      assertTrue(lastView.reopens(reopened[3]))
      assertFalse(lastView.reopens(Tabs))
      assertFalse(lastView.reopens(ObjectKey("Pod", "shop", "other")))
    } finally {
      scope.cancel()
      dir.deleteRecursively()
    }
  }

  @Test
  fun everyScreenIsKeptOrNamedAsNotReopened() {
    val sources = MainSources.kotlin
    val declared = sources.values.flatMap { source -> Regex("""data (?:object|class) (\w+)\b(?:(?!data (?:object|class) |\n\n)[\s\S])*? : (?:NavKey|IntegrationScreen)\b""").findAll(source).map { it.groupValues[1] } }.toSet()
    val kept = Regex("""subclass\((\w+)::class\)""").findAll(listOf("LastView", "IntegrationScreen").joinToString("\n") { sources.getValue("casa/nerds/lookout/navigation/$it.kt") }).map { it.groupValues[1] }.toSet()
    assertTrue(declared.size > 20)
    // OwnedLog is handed to navigate and never on the back stack.
    assertEquals(declared - setOf("ShellKey", "VeleroFileKey", "HelmReleaseKey", "OwnedLog"), kept)
  }
}
