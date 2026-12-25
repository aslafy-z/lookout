package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.page.PageHealth
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FluxSourcesTest {

  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun page(kind: String, obj: String, vararg users: FluxSources.User, complete: Boolean = true): KindPage = FluxSources.page(kind, json(obj), users.toList(), complete, now)

  private fun user(kind: String, json: String) = FluxSources.User(kind, json(json))

  private val commit = "4be1a7f0c2d9e1aa77d02b1aa5c3e9f001122334"

  @Test
  fun aGitRepositoryTellsItsCommitAndWhatIsMadeFromIt() {
    val ready = """"status":{"conditions":[{"type":"Ready","status":"True"}]}"""
    val page =
      page(
        "GitRepository",
        """{"metadata":{"namespace":"flux-system","name":"homelab"},"spec":{"url":"ssh://git@github.com/acme/homelab.git","interval":"5m","ref":{"branch":"main","semver":">=1.0"},"secretRef":{"name":"deploy-key"}},
        "status":{"artifact":{"revision":"main@sha1:$commit","lastUpdateTime":"2026-12-24T09:00:00Z"},"conditions":[{"type":"Ready","status":"True"}]}}""",
        user("Kustomization", """{"metadata":{"namespace":"flux-system","name":"infra"},"spec":{"sourceRef":{"kind":"GitRepository","name":"homelab"}},$ready}"""),
        user("Kustomization", """{"metadata":{"namespace":"shop","name":"web"},"spec":{"sourceRef":{"kind":"GitRepository","name":"homelab","namespace":"flux-system"}},"status":{"conditions":[{"type":"Ready","status":"False","reason":"BuildFailed"}]}}"""),
        user("Kustomization", """{"metadata":{"namespace":"shop","name":"other"},"spec":{"sourceRef":{"kind":"GitRepository","name":"homelab"}},$ready}"""),
      )
    val en = page.en()
    assertEquals("Ready", en.headline)
    assertEquals("4be1a7f" to "revision", en.stats.first().let { it.value to it.label })
    assertEquals("fetched", en.stats.last().label)
    // Flux follows the version range where both are set.
    assertEquals(listOf("Address" to "ssh://git@github.com/acme/homelab.git", "Version range" to ">=1.0", "Revision" to "main@sha1:$commit", "Interval" to "5m"), en.rows)
    assertEquals(listOf("https://github.com/acme/homelab", "https://github.com/acme/homelab/commit/$commit"), page.rows.mapNotNull { page.urls[it.second] })
    assertEquals(listOf("secret" to Ref("Secret", "flux-system", "deploy-key")), en.links)
    assertEquals("Used by", en.listTitle)
    // The one that failed first; one of the same name in another namespace is not this one.
    assertEquals(listOf(Triple("web", "Kustomization · shop · Not ready", false), Triple("infra", "Kustomization", true)), en.entries.map { Triple(it.title, it.detail, it.ok) })
  }

  @Test
  fun aSourceThatFailsMarksWhatItStillHolds() {
    val page = page("GitRepository", """{"spec":{"url":"https://forge.example/homelab"},"status":{"artifact":{"revision":"main@sha1:$commit"},"conditions":[{"type":"Ready","status":"False","reason":"GitOperationFailed","message":"authentication required"}]}}""")
    val en = page.en()
    assertEquals("GitOperationFailed: authentication required", en.problem)
    assertEquals(listOf(Stat("4be1a7f", "revision", true)), en.stats)
    assertEquals("master", en.rows.first { it.first == "Branch" }.second)
    assertEquals("No Kustomization or HelmRelease is made from it.", en.empty)
    // Users that could not be read are not told as none.
    val unread = page("GitRepository", """{"spec":{"url":"https://forge.example/homelab"}}""", complete = false).en()
    assertNull(unread.listTitle)
    assertNull(unread.empty)
  }

  @Test
  fun anAddressIsShownWithoutItsLogin() {
    val page = page("GitRepository", """{"spec":{"url":"https://robot:s3cret@github.com/acme/homelab"}}""")
    assertEquals("https://<hidden>@github.com/acme/homelab", page.en().rows.first().second)
    assertEquals(listOf("https://github.com/acme/homelab"), page.urls.values.toList())
  }

  @Test
  fun aChartNamesItsRepositoryAndTheReleaseItWasMadeFor() {
    val chart = """{"metadata":{"namespace":"flux-system","name":"media-jellyfin"},"spec":{"chart":"jellyfin","version":"2.x","sourceRef":{"kind":"HelmRepository","name":"charts"}},"status":{"artifact":{"revision":"2.3.1"}}}"""
    val release = user("HelmRelease", """{"metadata":{"namespace":"media","name":"jellyfin"},"spec":{"chart":{"spec":{"sourceRef":{"kind":"HelmRepository","name":"charts","namespace":"flux-system"}}}},"status":{"helmChart":"flux-system/media-jellyfin"}}""")
    val page = page("HelmChart", chart, release).en()
    assertEquals("2.3.1", page.stats.single().value)
    assertEquals(listOf("Chart" to "jellyfin", "Version" to "2.x", "Source" to "HelmRepository/charts", "Revision" to "2.3.1"), page.rows)
    assertEquals(listOf("source" to Ref("HelmRepository", "flux-system", "charts", "source.toolkit.fluxcd.io")), page.links)
    assertEquals(listOf("jellyfin"), page.entries.map { it.title })
    // The same release is made from the repository too.
    assertEquals(listOf("jellyfin"), page("HelmRepository", """{"metadata":{"namespace":"flux-system","name":"charts"},"spec":{"url":"https://charts.example.com"}}""", release).entries.map { it.title })
  }

  @Test
  fun anOciHelmRepositoryHasNoState() {
    val page = page("HelmRepository", """{"spec":{"type":"oci","url":"oci://ghcr.io/acme/charts"}}""")
    assertNull(page.headline)
    assertNull(page.health)
    assertEquals(PageHealth.PENDING, page("HelmRepository", """{"spec":{"url":"https://charts.example.com"}}""").health)
  }

  @Test
  fun anOciRepositoryAndABucketTellWhatTheyFollow() {
    val oci = page("OCIRepository", """{"spec":{"url":"oci://ghcr.io/acme/manifests"},"status":{"artifact":{"revision":"latest@sha256:${commit}aabb"},"conditions":[{"type":"Ready","status":"True"}]}}""").en()
    assertEquals("latest", oci.rows.first { it.first == "Tag" }.second)
    assertEquals("latest@4be1a7f", oci.stats.single().value)
    val bucket = page("Bucket", """{"spec":{"bucketName":"manifests","endpoint":"s3.example.com"},"status":{"artifact":{"revision":"sha256:$commit"},"conditions":[{"type":"Ready","status":"True"}]}}""").en()
    assertEquals(emptyList<Stat>(), bucket.stats)
    assertEquals(listOf("Bucket" to "manifests", "Endpoint" to "s3.example.com", "Revision" to "sha256:$commit"), bucket.rows)
  }
}
