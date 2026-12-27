package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FluxPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  @Test
  fun aKustomizationReadyFailingAndSuspended() {
    val ready =
      FluxPages.kustomization(
        json(
          """{"metadata":{"namespace":"flux-system"},"spec":{"path":"./apps","interval":"10m","prune":true,"sourceRef":{"kind":"GitRepository","name":"homelab"},"dependsOn":[{"name":"infra"}]},
          "status":{"lastAppliedRevision":"main@sha1:4be1a7f0c2d9e1","lastAttemptedRevision":"main@sha1:4be1a7f0c2d9e1","conditions":[{"type":"Ready","status":"True"}]}}"""
        )
      ).en()
    assertEquals(listOf(Stat("4be1a7f", "applied revision")), ready.stats)
    assertEquals(
      listOf("source" to Ref("GitRepository", "flux-system", "homelab", "source.toolkit.fluxcd.io"), "depends on" to Ref("Kustomization", "flux-system", "infra", "kustomize.toolkit.fluxcd.io")),
      ready.links,
    )
    val failing =
      FluxPages.kustomization(
        json(
          """{"metadata":{"namespace":"flux-system"},"spec":{"sourceRef":{"kind":"GitRepository","name":"homelab"}},
          "status":{"lastAppliedRevision":"main@sha1:4be1a7f0","lastAttemptedRevision":"main@sha1:99aa00bb","conditions":[{"type":"Ready","status":"False","reason":"BuildFailed","message":"kustomize build failed"}]}}"""
        )
      ).en()
    assertEquals("Not ready", failing.headline)
    assertEquals("BuildFailed: kustomize build failed", failing.problem)
    assertEquals(listOf(Stat("4be1a7f", "applied revision", true)), failing.stats)
    assertEquals("main@sha1:99aa00bb", failing.rows.first { it.first == "Attempted revision" }.second)
    val suspended = FluxPages.kustomization(json("""{"spec":{"suspend":true},"status":{"conditions":[{"type":"Ready","status":"False","reason":"x"}]}}""")).en()
    assertEquals("Suspended", suspended.headline)
    assertNull(suspended.problem)
  }

  @Test
  fun aKustomizationThatTriesAgainAfterAFailureIsNotReady() {
    fun page(last: String) = FluxPages.kustomization(json("""{"spec":{},"status":{"conditions":[{"type":"Ready","status":"Unknown","reason":"Progressing"}],"history":[{"lastReconciledStatus":"$last"}]}}""")).en()
    assertEquals("Not ready", page("HealthCheckFailed").headline)
    assertEquals("Last attempt failed (HealthCheckFailed), trying again", page("HealthCheckFailed").problem)
    assertEquals("Reconciling", page("ReconciliationSucceeded").headline)
    assertNull(page("ReconciliationSucceeded").problem)
  }

  private fun failing(message: String) =
    json(
      """{"metadata":{"namespace":"flux-system"},
      "spec":{"sourceRef":{"kind":"GitRepository","name":"homelab"},"healthChecks":[{"apiVersion":"helm.toolkit.fluxcd.io/v2","kind":"HelmRelease","name":"charts"}]},
      "status":{"lastAppliedRevision":"main@sha1:77d02b1aa5c3e9f0011223344be1a7f0c2d9e1aa","lastAttemptedRevision":"main@sha1:4be1a7f0c2d9e1aa77d02b1aa5c3e9f001122334",
      "inventory":{"entries":[{"id":"shop_web_apps_Deployment","v":"v1"},{"id":"_system:shop_rbac.authorization.k8s.io_ClusterRole","v":"v1"},{"id":"shop_web__Service","v":"v1"}]},
      "conditions":[{"type":"Ready","status":"False","reason":"HealthCheckFailed","message":"$message"}]}}"""
    )

  @Test
  fun theObjectsAFailureNamesAreRows() {
    val page =
      FluxPages.kustomization(
        failing("health check failed after 5m0s: timeout waiting for: [Deployment/shop/web status: 'InProgress', HelmRelease/flux-system/charts status: 'Failed', ClusterRole/system:shop status: 'NotFound', Deployment/other/web status: 'InProgress', Deployment/shop/web status: 'InProgress']")
      ).en()
    val rows = page.sections.single()
    assertEquals("Objects that failed", rows.title)
    // One that neither the inventory nor a health check holds has no group to open it by.
    assertEquals(
      listOf(
        Ref("Deployment", "shop", "web", "apps") to "Deployment · shop · InProgress",
        Ref("HelmRelease", "flux-system", "charts", "helm.toolkit.fluxcd.io") to "HelmRelease · Failed",
        Ref("ClusterRole", null, "system:shop", "rbac.authorization.k8s.io") to "ClusterRole · NotFound",
      ),
      rows.entries.map { it.target to it.detail },
    )
    // What could not be applied is named without a state.
    assertEquals(listOf("Service · shop"), FluxPages.kustomization(failing("Service/shop/web dry-run failed (Invalid): spec.ports: Required value")).en().sections.single().entries.map { it.detail })
    assertEquals(emptyList<Any>(), FluxPages.kustomization(failing("kustomize build failed: no such file")).lists)
  }

  @Test
  fun aRevisionOpensItsCommitWhereItsRepositoryIsKnown() {
    val obj = failing("kustomize build failed")
    val page = FluxPages.kustomization(obj, json("""{"spec":{"url":"ssh://git@gitlab.example.com/acme/homelab.git"}}"""))
    assertEquals(
      listOf("https://gitlab.example.com/acme/homelab/-/commit/77d02b1aa5c3e9f0011223344be1a7f0c2d9e1aa", "https://gitlab.example.com/acme/homelab/-/commit/4be1a7f0c2d9e1aa77d02b1aa5c3e9f001122334"),
      page.rows.mapNotNull { page.urls[it.second] },
    )
    assertEquals(emptyMap<Any, Any>(), FluxPages.kustomization(obj, json("""{"spec":{"url":"https://forge.example/acme/homelab"}}""")).urls)
    assertEquals(emptyMap<Any, Any>(), FluxPages.kustomization(obj).urls)
  }

  private val a = "4be1a7f0c2d9e1aa77d02b1aa5c3e9f001122334"
  private val b = "9c0d3e5f7a1b2c3d4e5f60718293a4b5c6d7e8f9"
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun kept(digest: String, first: String, last: String, commit: String, status: String = "ReconciliationSucceeded", took: String = "0s", times: Int = 9) =
    """{"digest":"sha256:$digest","firstReconciled":"2026-12-$first:00Z","lastReconciled":"2026-12-$last:00Z","lastReconciledStatus":"$status","lastReconciledDuration":"$took","totalReconciliations":$times,"metadata":{"revision":"main@sha1:$commit"}}"""

  private fun changes(vararg history: String, url: String = "https://github.com/acme/homelab"): List<Entry> {
    val page = FluxPages.kustomization(json("""{"spec":{},"status":{"history":[${history.joinToString(",")}]}}"""), json("""{"spec":{"url":"$url"}}"""), now)
    return page.lists.firstOrNull { it.key == "flux-history" }?.entries.orEmpty()
  }

  @Test
  fun aKustomizationListsWhatItAppliedLast() {
    val rows = changes(kept("22", "24T11:48", "24T11:58", b, "HealthCheckFailed"), kept("11", "20T12:00", "24T11:38", a))
    assertEquals(listOf("main@9c0d3e5" to "12 min ago · HealthCheckFailed", "main@4be1a7f" to "4 d ago"), rows.map { it.title to it.detail?.en() })
    assertEquals(listOf("https://github.com/acme/homelab/compare/$a...$b", "https://github.com/acme/homelab/commit/$a"), rows.map { it.url })
    assertEquals("a forge that is not known", listOf(null, null), changes(kept("22", "24T11:48", "24T11:58", b), kept("11", "20T12:00", "24T11:38", a), url = "https://forge.example/acme/homelab").map { it.url })
  }

  @Test
  fun aRevisionTheChangesHaveIsNoRow() {
    fun rows(applied: String, attempted: String) =
      FluxPages.kustomization(json("""{"spec":{},"status":{"lastAppliedRevision":"main@sha1:$applied","lastAttemptedRevision":"main@sha1:$attempted","history":[${kept("11", "20T12:00", "24T11:58", a)}]}}"""), now = now).en().rows
    assertEquals(emptyList<Any>(), rows(a, a))
    assertEquals(listOf("Attempted revision" to "main@sha1:$b"), rows(a, b))
    assertEquals(listOf("Applied revision" to "main@sha1:$b"), rows(b, a))
  }

  @Test
  fun manifestsThatCameBackAreDatedByTheirReturn() {
    assertEquals(listOf("22 min ago", "3 h ago"), changes(kept("11", "20T12:00", "24T11:58", a), kept("22", "24T09:00", "24T11:38", b)).map { it.detail?.en() })
  }

  @Test
  fun aHealthCheckThatFailedForAWhileDatesNoManifestsAgain() {
    val rows = changes(kept("22", "20T12:00", "24T11:58", b), kept("22", "24T09:00", "24T11:38", b, "HealthCheckFailed"), kept("33", "24T08:00", "24T08:30", a, "ReconciliationFailed"), kept("11", "10T12:00", "20T11:50", a))
    assertEquals(listOf("4 d ago", "3 h ago · HealthCheckFailed"), rows.take(2).map { it.detail?.en() })
  }

  @Test
  fun theSameManifestsAreComparedWithTheOnesBeforeThem() {
    val rows = changes(kept("22", "24T11:50", "24T11:58", b), kept("22", "24T11:40", "24T11:45", b, "HealthCheckFailed"), kept("11", "20T12:00", "24T11:38", a))
    assertEquals(List(2) { "https://github.com/acme/homelab/compare/$a...$b" }, rows.take(2).map { it.url })
  }

  /** When Now says that the [history] of a Kustomization brought new manifests. */
  private fun told(vararg history: String): List<String> =
    FluxModule.changes(FluxLists(listOf(json("""{"metadata":{"namespace":"flux-system","name":"apps"},"status":{"history":[${history.joinToString(",")}]}}""")), emptyList(), emptyList()), now).map { it.at.toString() }

  @Test
  fun nowTellsTheManifestsAppliedThisWeek() {
    assertEquals(
      listOf("2026-12-24T11:48:00Z", "2026-12-20T12:00:00Z"),
      told(kept("22", "24T11:48", "24T11:58", b), kept("11", "20T12:00", "24T11:38", a), kept("33", "10T12:00", "20T11:50", b)),
    )
    assertEquals("once, whatever ways it ended", listOf("2026-12-24T11:40:00Z"), told(kept("22", "24T11:50", "24T11:58", b), kept("22", "24T11:40", "24T11:45", b, "HealthCheckFailed")))
    assertEquals("refused, then applied", listOf("2026-12-24T11:50:00Z"), told(kept("22", "24T11:50", "24T11:58", b), kept("22", "24T11:40", "24T11:45", b, "ReconciliationFailed")))
    assertEquals("refused", emptyList<Any>(), told(kept("22", "24T11:40", "24T11:45", b, "ReconciliationFailed")))
    assertEquals("came back", "2026-12-24T11:38:00Z", told(kept("11", "20T12:00", "24T11:58", a), kept("22", "24T09:00", "24T11:38", b)).first())
    assertEquals(emptyList<Any>(), told())
  }

  @Test
  fun aFailureOfManifestsThatWereThereIsNoChange() {
    val old = kept("11", "10T12:00", "20T11:50", a)
    val monday = listOf("2026-12-20T12:00:00Z")
    assertEquals("a crash", monday, told(kept("22", "20T12:00", "24T11:58", b), kept("22", "24T09:00", "24T11:38", b, "HealthCheckFailed"), old))
    assertEquals("still down", monday, told(kept("22", "24T09:00", "24T11:58", b, "HealthCheckFailed"), kept("22", "20T12:00", "24T08:50", b), old))
    assertEquals("others refused meanwhile", monday, told(kept("22", "20T12:00", "24T11:58", b), kept("33", "24T09:00", "24T11:38", a, "ReconciliationFailed"), old))
  }

  @Test
  fun manifestsCameWhenTheirReconciliationBeganNotWhenItsChecksEnded() {
    assertEquals(listOf("2026-12-24T11:33:00Z"), told(kept("22", "24T11:48", "24T11:48", b, "HealthCheckFailed", took = "15m0s", times = 1)))
    assertEquals("tried again", listOf("2026-12-24T11:33:00Z"), told(kept("22", "24T11:48", "24T12:18", b, "HealthCheckFailed", took = "15m0s", times = 3)))
    assertEquals(listOf("2026-12-24T11:46:00Z"), told(kept("22", "24T11:48", "24T11:48", b, took = "2m0s", times = 1)))
    assertEquals("how long the first one took is not kept", listOf("2026-12-24T11:48:00Z"), told(kept("22", "24T11:48", "24T11:58", b, took = "2m0s")))
  }

  @Test
  fun aFluxThatKeepsNoHistoryHasNoList() {
    assertEquals(emptyList<Entry>(), changes())
    assertEquals(emptyList<Entry>(), changes("""{"lastReconciledStatus":"HealthCheckFailed"}"""))
  }

  @Test
  fun aHelmReleaseWhoseUpgradeFailed() {
    val page =
      FluxPages.helmRelease(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"interval":"30m","chart":{"spec":{"chart":"jellyfin","version":"2.x","sourceRef":{"kind":"HelmRepository","name":"charts","namespace":"flux-system"}}}},
          "status":{"lastAttemptedRevision":"2.4.0","upgradeFailures":3,"history":[{"name":"jellyfin","namespace":"media","version":7,"chartName":"jellyfin","chartVersion":"2.3.1","appVersion":"10.10.3","status":"deployed"}],
          "conditions":[{"type":"Ready","status":"False","reason":"UpgradeFailed","message":"timed out waiting for the condition"}]}}"""
        )
      ).en()
    assertEquals("Not ready", page.headline)
    assertEquals("UpgradeFailed: timed out waiting for the condition", page.problem)
    assertEquals(listOf(Stat("2.3.1", "chart version", true), Stat("7", "release revision")), page.stats)
    assertEquals("jellyfin · 2.x", page.rows.first { it.first == "Chart" }.second)
    assertEquals("media/jellyfin · deployed", page.rows.first { it.first == "Release" }.second)
    assertEquals("3 upgrade", page.rows.first { it.first == "Failures" }.second)
    assertEquals(listOf("source" to Ref("HelmRepository", "flux-system", "charts", "source.toolkit.fluxcd.io")), page.links)
  }

  @Test
  fun aReleaseItsChipNamesIsNoRow() {
    fun release(status: String) =
      FluxPages.helmRelease(json("""{"metadata":{"namespace":"media","name":"jellyfin"},"spec":{},"status":{"history":[{"name":"jellyfin","namespace":"media","version":7,"status":"$status"}]}}""")).en()
    assertEquals(listOf("helm release" to Ref("Release", "media", "jellyfin", "helm.sh")), release("deployed").links)
    assertEquals(emptyList<Any>(), release("deployed").rows)
    assertEquals(listOf("Release" to "media/jellyfin · failed"), release("failed").rows)
  }

  @Test
  fun revisionsAreShortened() {
    assertEquals("main@4be1a7f", FluxPages.shortRevision("main@sha1:4be1a7f0c2d9e1"))
    assertEquals("4be1a7f", FluxPages.shortRevision("sha256:4be1a7f0c2d9e1"))
    assertEquals("6.1.0", FluxPages.shortRevision("6.1.0"))
  }
}
