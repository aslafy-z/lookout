package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.WorkloadLive
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.integrationScreen
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.now.whereOf
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class HelmModuleTest {
  private val now: Instant = Instant.parse("2026-12-07T12:00:00Z")

  private fun release(name: String, revision: Int, status: String, at: Instant = now.minusSeconds(900)) =
    HelmRevision("apps", name, revision, status, at, HelmStorage.SECRET).let { HelmRelease(it, listOf(it)) }

  private fun list(vararg releases: HelmRelease) = HelmList(releases.toList(), secretsDenied = false)

  @Test
  fun failedAndStuckReleasesNeedAPerson() {
    val items =
      HelmModule.problems(
        list(
          release("stuck", 1, "pending-install"),
          release("fine", 3, "deployed"),
          release("going", 2, "uninstalling"),
          release("broken", 4, "failed", now.minusSeconds(30)),
          release("busy", 7, "pending-upgrade", now.minusSeconds(30)),
          release("leaving", 7, "uninstalling", now.minusSeconds(30)),
        ),
        now,
      )
    assertEquals(listOf(HelmModule.item("apps", "broken", "failed", 4, null), HelmModule.item("apps", "stuck", "pending-install", 1, now.minusSeconds(900).toString()), HelmModule.item("apps", "going", "uninstalling", 2, now.minusSeconds(900).toString())), items)
    assertEquals(listOf(Severity.FAIL, Severity.WARN, Severity.WARN), items.map { it.severity })
    assertEquals("Revision 4 failed", items[0].message.en())
    assertEquals("pending-install", items[1].event?.said?.en())
  }

  @Test
  fun aReleaseSaysWhatItIsAndOpensItsPage() {
    val item = HelmModule.item("apps", "broken", "failed", 4, null)
    assertEquals("Helm release · apps", whereOf(item)?.en())
    assertEquals(HelmReleaseKey("apps", "broken"), integrationScreen(item.target(null) as ObjectKey))
  }

  @Test
  fun aReleaseFluxAlreadyTellsOfIsNotListedTwice() {
    val helm = listOf(HelmModule.item("media", "jellyfin", "failed", 8, null), HelmModule.item("apps", "broken", "failed", 1, null))
    val flux = listOf(FluxModule.item("HelmRelease", "media", "jellyfin", raw("upgrade failed"), failing = true), FluxModule.item("Kustomization", "apps", "broken", raw("x"), failing = true))
    assertEquals(flux + helm[1], IntegrationModules.items(mapOf(IntegrationKind.HELM to helm, IntegrationKind.FLUX to flux)))
    assertEquals(helm, IntegrationModules.items(mapOf<IntegrationKind, List<AttentionItem>>(IntegrationKind.HELM to helm)))
  }

  @Test
  fun theTileCountsTheReleasesDeployedAndWaitsForItsFirstRead() {
    assertEquals("1/2" to "Helm releases", HelmModule.tile(list(release("a", 1, "deployed"), release("b", 1, "failed"))).let { it.value?.en() to it.label.en() })
    assertNull(HelmModule.tile(null).value)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun aListWithAPendingReleaseIsToldAgainAsTimePasses() = runTest {
    val objects =
      object : LiveObjects {
        override suspend fun versionOf(group: String, kind: String): String? = null

        override fun watch(type: ResourceType, namespace: String, name: String): Flow<WorkloadLive> = emptyFlow()
      }
    val read = MutableStateFlow(Loaded(list(release("busy", 7, "pending-upgrade"))))
    val told = mutableListOf<HelmList?>()
    backgroundScope.launch { HelmModule.live(read, objects) {}.collect { told += it.value } }
    runCurrent()
    assertEquals(1, told.size)
    advanceTimeBy(61_000)
    assertEquals(2, told.size)
    assertEquals(told[0], told[1])
    assertNotSame("another list: Now works it out again", told[0], told[1])
    read.value = Loaded(list(release("busy", 7, "deployed")))
    runCurrent()
    advanceTimeBy(600_000)
    assertEquals("nothing pending: nothing to look at again", 3, told.size)
    read.value = Loaded(list(release("going", 2, "uninstalling")))
    runCurrent()
    advanceTimeBy(61_000)
    assertEquals("an uninstall may have stopped too", 5, told.size)
  }
}
