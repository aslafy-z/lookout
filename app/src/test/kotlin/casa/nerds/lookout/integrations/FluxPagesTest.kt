package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.en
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
    assertEquals(listOf(Stat("Ready", "status"), Stat("4be1a7f", "applied revision")), ready.stats)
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
    assertEquals(Stat("4be1a7f", "applied revision", true), failing.stats[1])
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
    assertEquals(listOf(Stat("Not ready", "status", true), Stat("2.3.1", "chart version", true), Stat("7", "release revision")), page.stats)
    assertEquals("jellyfin · 2.x", page.rows.first { it.first == "Chart" }.second)
    assertEquals("media/jellyfin · deployed", page.rows.first { it.first == "Release" }.second)
    assertEquals("3 upgrade", page.rows.first { it.first == "Failures" }.second)
    assertEquals(listOf("source" to Ref("HelmRepository", "flux-system", "charts", "source.toolkit.fluxcd.io")), page.links)
  }

  @Test
  fun revisionsAreShortened() {
    assertEquals("main@4be1a7f", FluxPages.shortRevision("main@sha1:4be1a7f0c2d9e1"))
    assertEquals("4be1a7f", FluxPages.shortRevision("sha256:4be1a7f0c2d9e1"))
    assertEquals("6.1.0", FluxPages.shortRevision("6.1.0"))
  }
}
