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
