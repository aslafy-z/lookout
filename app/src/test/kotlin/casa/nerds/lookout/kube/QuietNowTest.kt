package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoHistory
import casa.nerds.lookout.integrations.ArgoMeta
import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.ArgoOperation
import casa.nerds.lookout.integrations.ArgoStatus
import casa.nerds.lookout.integrations.ArgoSync
import casa.nerds.lookout.integrations.CertManagerLists
import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmModule
import casa.nerds.lookout.integrations.HelmRelease
import casa.nerds.lookout.integrations.HelmRevision
import casa.nerds.lookout.integrations.HelmStorage
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietNowTest {
  private val now = Instant.parse("2026-12-08T12:00:00Z")

  private fun inDays(days: Long) = now.plus(Duration.ofDays(days))

  private fun certificate(name: String, ends: Instant, renews: Instant?, ready: String = "True"): JsonObject {
    val renewal = renews?.let { ""","renewalTime":"$it"""" }.orEmpty()
    return Json.parseToJsonElement(
      """{"metadata":{"namespace":"home","name":"$name","creationTimestamp":"2026-01-01T00:00:00Z"},
      "status":{"notAfter":"$ends"$renewal,"conditions":[{"type":"Ready","status":"$ready"}]}}"""
    ) as JsonObject
  }

  @Test
  fun aCertificateIsToldFromThirtyDaysBeforeItsEnd() {
    val listed = CertManagerModule.endsAhead(CertManagerLists(listOf(certificate("far", inDays(31), inDays(1)), certificate("later", inDays(30), inDays(2)), certificate("sooner", inDays(12), inDays(-1)))), now)
    assertEquals(listOf("sooner", "later"), listed.map { it.name })
    assertEquals(inDays(2), listed.last().renews)
    // A renewal already due is not told as one to come.
    assertNull(listed.first().renews)
  }

  @Test
  fun aCertificateThatIsAnItemOfNowIsNotToldAgain() {
    val notRenewed = certificate("late", inDays(3), inDays(-27))
    val notReady = certificate("broken", inDays(20), inDays(1), ready = "False")
    val over = certificate("over", inDays(-1), null)
    assertEquals(3, CertManagerModule.problems(CertManagerLists(listOf(notRenewed, notReady, over)), now).size)
    assertTrue(CertManagerModule.endsAhead(CertManagerLists(listOf(notRenewed, notReady, over)), now).isEmpty())
  }

  @Test
  fun theKubeconfigCertificateIsToldBetweenThirtyDaysAndItsLastDays() {
    fun told(days: Long) = QuietNow.kubeconfigCertificate(CertificateEnd(inDays(days).epochSecond, CertificateEnd.KUBECONFIG_SOON), now)
    assertNull(told(31))
    assertEquals(ComingUp.KubeconfigCertificate(inDays(30)), told(30))
    assertEquals(ComingUp.KubeconfigCertificate(inDays(15)), told(15))
    // From there on it is an item.
    assertNull(told(14))
    assertNull(told(-1))
    assertNull(QuietNow.kubeconfigCertificate(null, now))
  }

  private fun fill(name: String, used: Long, shared: Boolean = false) = ClaimFill("shop", name, used, 100, null, null, "n1", "p", listOf("p"), shared)

  @Test
  fun aVolumeIsToldFrom70UntilItIsAnItem() {
    val use = VolumeUse(listOf(fill("a", 69), fill("b", 70), fill("c", 84), fill("d", 85), fill("node", 80, shared = true)).associateBy { "${it.namespace}/${it.claim}" })
    assertEquals(listOf("c" to 84, "b" to 70), QuietNow.volumes(use).map { it.name to it.percent })
  }

  @Test
  fun comingUpListsWhatHasADateFirstAndCountsPastFive() {
    val certificates = (1L..4L).map { ComingUp.Certificate("home", "c$it", inDays(it * 5), null, "cert-manager.io") }
    val volumes = listOf(ComingUp.Volume("shop", "a", 80, 80, 100), ComingUp.Volume("shop", "b", 75, 75, 100))
    val all = QuietNow.comingUp(ComingUp.KubeconfigCertificate(inDays(17)), certificates, volumes)
    assertEquals(listOf("c1", "c2", "c3", "kubeconfig", "c4"), all.shown.map { (it as? ComingUp.Certificate)?.name ?: "kubeconfig" })
    assertEquals(2, all.more)
    assertTrue(QuietNow.comingUp(null, emptyList(), emptyList()).isEmpty)
  }

  @Test
  fun plannedRunsComeFirstAndLeaveOnceTheirTimeHasPassed() {
    val runs = listOf(ComingUp.Run("Schedule", "velero", "nightly", now.plusSeconds(1800), "velero.io"), ComingUp.Run("CronJob", "media", "backup", now.plusSeconds(600)), ComingUp.Run("CronJob", "media", "gone", now.minusSeconds(5)))
    val all = QuietNow.comingUp(null, listOf(ComingUp.Certificate("home", "c", inDays(5), null, "cert-manager.io")), listOf(ComingUp.Volume("shop", "a", 80, 80, 100)), runs, now)
    assertEquals(listOf("backup", "nightly", "c", "a"), all.shown.map { (it as? ComingUp.Run)?.name ?: (it as? ComingUp.Certificate)?.name ?: (it as ComingUp.Volume).name })
  }

  private fun app(name: String, finished: String?, phase: String = "Succeeded", history: List<ArgoHistory> = emptyList(), revision: String? = null) =
    ArgoApp(ArgoMeta(name, "argocd"), status = ArgoStatus(sync = ArgoSync("Synced", revision), history = history, operationState = finished?.let { ArgoOperation(phase = phase, finishedAt = it) }))

  @Test
  fun anAppIsToldForItsSyncsOfTheWeek() {
    val commit = "3f9c2ab0d1e4f5a6b7c8d9e0f1a2b3c4d5e6f708"
    val syncs =
      ArgoModule.synced(
        listOf(
          app("home", "2026-12-07T12:00:00Z", revision = commit),
          app("old", "2026-11-30T12:00:00Z"),
          app("failed", "2026-12-08T11:00:00Z", phase = "Failed"),
          app("kept", null, history = listOf(ArgoHistory(revision = "1.2.3", deployedAt = "2026-12-01T12:00:00Z"), ArgoHistory(revision = "1.3.0", deployedAt = "2026-12-08T10:00:00Z"))),
          app("never", null),
        ),
        now,
      )
    assertEquals(listOf("home: Argo CD app · synced to 3f9c2ab at 2026-12-07T12:00:00Z", "kept: Argo CD app · synced to 1.3.0 at 2026-12-08T10:00:00Z", "kept: Argo CD app · synced to 1.2.3 at 2026-12-01T12:00:00Z"), syncs.map { "${it.name}: ${it.said.en()} at ${it.at}" })
    assertEquals("the last one of each", listOf("1.3.0", "3f9c2ab"), QuietNow.lately(0, syncs).shown.map { it.said.en().substringAfterLast(' ') })
  }

  private fun release(name: String, revision: Int, status: String, at: Instant?) = HelmRevision("home", name, revision, status, at, HelmStorage.SECRET).let { HelmRelease(it, listOf(it)) }

  @Test
  fun aReleaseIsToldForARevisionDeployedThisWeek() {
    val revisions =
      HelmModule.revised(listOf(release("homepage", 4, Helm.DEPLOYED, inDays(-1)), release("old", 2, Helm.DEPLOYED, inDays(-8)), release("broken", 2, Helm.FAILED, inDays(-1)), release("undated", 1, Helm.DEPLOYED, null)), now)
    assertEquals(listOf("Release homepage: Helm release · home · revision 4 at ${inDays(-1)}"), revisions.map { "${it.kind} ${it.name}: ${it.said.en()} at ${it.at}" })
  }

  @Test
  fun latelyListsTheNewestFirstInTheRoomComingUpLeaves() {
    val syncs = (1L..4L).map { Change("Application", "argoproj.io", "argocd", "app$it", raw("synced"), now.minus(Duration.ofHours(it * 10))) }
    val revisions = (1L..3L).map { Change("Release", "helm.sh", "home", "r$it", raw("revision 1"), now.minus(Duration.ofHours(it * 10 + 5))) }
    val lately = QuietNow.lately(0, syncs, revisions)
    assertEquals(listOf("app1", "r1", "app2", "r2", "app3"), lately.shown.map { it.name })
    assertEquals(2, lately.more)
    assertEquals(4 to 3, QuietNow.lately(2, syncs, revisions).let { it.shown.size to it.more })
    assertEquals(2 to 5, QuietNow.lately(5, syncs, revisions).let { it.shown.size to it.more })
  }
}
