package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages of the kinds that bring a new image to Git. */
class FluxImagesTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")
  private val ready = """"conditions":[{"type":"Ready","status":"True"}]"""

  private fun page(kind: String, spec: String, status: String) =
    FluxModule.page(FluxImages.GROUP, kind, Json.parseToJsonElement("""{"metadata":{"namespace":"flux-system","name":"web"},"spec":$spec,"status":$status}""").jsonObject, now)!!

  @Test
  fun aRepositoryTellsItsTagsAndItsLastScan() {
    val page =
      page("ImageRepository", """{"image":"ghcr.io/acme/web","interval":"5m","secretRef":{"name":"ghcr"}}""", """{"lastScanResult":{"tagCount":42,"scanTime":"2026-12-24T11:57:00Z","latestTags":["1.5.0","1.4.2"]},$ready}""").en()
    assertEquals("Ready", page.headline)
    assertEquals(listOf("42" to "tags", "3 min ago" to "scanned"), page.stats.map { it.value to it.label })
    assertEquals(listOf("Image" to "ghcr.io/acme/web", "Interval" to "5m"), page.rows)
    assertEquals(listOf("1.5.0", "1.4.2"), page.sections.single().entries.map { it.title })
    assertEquals(listOf("secret" to Ref("Secret", "flux-system", "ghcr")), page.links)
  }

  @Test
  fun aRepositoryThatFailsMarksItsLastScan() {
    val failed = """"conditions":[{"type":"Ready","status":"False","reason":"ReadOperationFailed","message":"denied"}]"""
    val page = page("ImageRepository", """{"image":"ghcr.io/acme/web"}""", """{"lastScanResult":{"tagCount":42,"scanTime":"2026-12-24T09:00:00Z"},$failed}""").en()
    assertEquals("ReadOperationFailed: denied", page.problem)
    assertTrue(page.stats.last().warn)
  }

  @Test
  fun aPolicyTellsTheImageItPickedAndByWhichRule() {
    val spec = """{"imageRepositoryRef":{"name":"web","namespace":"apps"},"filterTags":{"pattern":"^main-(?P<ts>.*)"},"policy":{"numerical":{"order":"asc"}}}"""
    val status = """{"latestRef":{"name":"registry.example.com:5000/web","tag":"main-12","digest":"sha256:aa"},"observedPreviousRef":{"name":"registry.example.com:5000/web","tag":"main-9"},$ready}"""
    val page = page("ImagePolicy", spec, status).en()
    assertEquals(listOf(Stat("main-12", "latest tag")), page.stats)
    assertEquals(
      listOf("Latest image" to "registry.example.com:5000/web:main-12", "Image before" to "registry.example.com:5000/web:main-9", "Takes" to "the highest number", "Tag filter" to "^main-(?P<ts>.*)"),
      page.rows,
    )
    assertEquals(listOf("image repository" to Ref("ImageRepository", "apps", "web", FluxImages.GROUP)), page.links)
  }

  @Test
  fun aPolicyOfV1beta2NamesItsImageAsOneText() {
    val page = page("ImagePolicy", """{"imageRepositoryRef":{"name":"web"},"policy":{"semver":{"range":"1.x"}}}""", """{"latestImage":"ghcr.io/acme/web:1.5.0",$ready}""").en()
    assertEquals("1.5.0", page.stats.single().value)
    assertEquals(listOf("Latest image" to "ghcr.io/acme/web:1.5.0", "Version range" to "1.x"), page.rows)
  }

  @Test
  fun anAutomationTellsItsLastPushAndTheImagesItUpdates() {
    val spec = """{"sourceRef":{"kind":"GitRepository","name":"homelab"},"interval":"30m","git":{"checkout":{"ref":{"branch":"main"}},"push":{"branch":"images"}},"update":{"path":"./apps","strategy":"Setters"}}"""
    val status = """{"lastPushTime":"2026-12-22T12:00:00Z","lastAutomationRunTime":"2026-12-24T11:50:00Z","lastPushCommit":"4be1a7f0","observedPolicies":{"web":{"name":"ghcr.io/acme/web","tag":"1.5.0"}},$ready}"""
    val page = page("ImageUpdateAutomation", spec, status).en()
    assertEquals(listOf("last push", "last run"), page.stats.map { it.label })
    assertEquals(listOf("Source" to "GitRepository/homelab", "Path" to "./apps", "Pushes to" to "images", "Last commit" to "4be1a7f0", "Interval" to "30m"), page.rows)
    val image = page.sections.single().entries.single()
    assertEquals("web" to "ghcr.io/acme/web:1.5.0", image.title to image.detail)
    assertEquals(Ref("ImagePolicy", "flux-system", "web", FluxImages.GROUP), image.target)
  }

  @Test
  fun anotherKindOfTheGroupHasNoPageOfItsOwn() {
    assertNull(FluxModule.page(FluxImages.GROUP, "ImageMirror", Json.parseToJsonElement("{}").jsonObject, now))
  }
}
