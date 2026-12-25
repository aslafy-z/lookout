package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FluxWritesTest {
  private val now = Instant.parse("2026-12-24T18:00:00Z")

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  /** An API server that holds [objects] by the end of their path; [after] is what each becomes once its patch was handled. */
  private class Api(private val objects: Map<String, JsonObject>, private val after: Map<String, JsonObject> = emptyMap()) : WriteApi {
    val patched = mutableListOf<String>()

    override val versionOf: VersionOf = { g, k -> KnownVersions.of(g, k)?.versions?.first() }

    private fun Map<String, JsonObject>.at(path: String) = entries.firstOrNull { path.endsWith(it.key) }?.value

    override suspend fun get(path: String): JsonObject = objects.at(path) ?: error("no $path")

    override suspend fun patch(path: String, body: String): Sent {
      patched += path
      return Sent("PATCH", path, body)
    }

    override suspend fun wouldBe(path: String, body: String): JsonObject = error("nothing is asked")

    override suspend fun create(path: String, body: String): Sent = error("nothing is created")

    override suspend fun until(path: String, atMost: Duration, late: Txt, ready: (JsonObject) -> Boolean): JsonObject? = after.at(path)?.let { if (ready(it)) it else throw TxtException(late) }
  }

  private fun handled(ready: String, reason: String = "", more: String = "") =
    json("""{"status":{"lastHandledReconcileAt":"$now","conditions":[{"type":"Ready","status":"$ready","reason":"$reason"}]$more}}""")

  private fun actions(kind: String, group: String, obj: String): List<ModuleWrite> = IntegrationModules.actions(group, kind, json(obj), "/x/$kind")

  @Test
  fun aKustomizationHasItsSourceFetchedBeforeIt() = runTest {
    val apps = actions("Kustomization", FluxPages.KUSTOMIZE, """{"metadata":{"namespace":"flux-system","name":"apps"},"spec":{"sourceRef":{"kind":"GitRepository","name":"home"}}}""").first() as FluxWrites.Reconcile
    assertEquals(Ref("GitRepository", "flux-system", "home", FluxPages.SOURCE), apps.source)
    val api = Api(mapOf("/home" to json("{}")), after = mapOf("/home" to handled("True")))
    val sent = apps.askedAt(now).send(api)
    assertEquals(listOf("/apis/source.toolkit.fluxcd.io/v1/namespaces/flux-system/gitrepositories/home", "/x/Kustomization"), api.patched)
    assertEquals("both requests are shown", api.patched, (sent.ahead + sent).map { it.path })
    assertTrue((sent.ahead + sent).all { it.body == FluxWrites.reconcile(now) })
    val alone = Api(emptyMap())
    val asked = apps.copy(fetchFirst = false).askedAt(now).send(alone)
    assertEquals(listOf("/x/Kustomization"), alone.patched)
    assertTrue(asked.ahead.isEmpty())
  }

  @Test
  fun aSourceIsNamedByItsNameWhateverItHolds() = runTest {
    val apps = actions("Kustomization", FluxPages.KUSTOMIZE, """{"metadata":{"namespace":"team","name":"apps"},"spec":{"sourceRef":{"kind":"GitRepository","name":"../../configmaps/web#"}}}""").first() as FluxWrites.Reconcile
    val api = Api(mapOf("/..%2F..%2Fconfigmaps%2Fweb%23" to json("{}")), after = mapOf("web%23" to handled("True")))
    val _ = apps.askedAt(now).send(api)
    assertEquals("/apis/source.toolkit.fluxcd.io/v1/namespaces/team/gitrepositories/..%2F..%2Fconfigmaps%2Fweb%23", api.patched.first())
  }

  @Test
  fun theScanOfARegistryAndTheCommitOfItsImagesAreAskedAlone() {
    fun asked(kind: String, spec: String) = actions(kind, FluxImages.GROUP, """{"metadata":{"namespace":"flux-system","name":"web"},"spec":$spec}""")
    val scan = asked("ImageRepository", """{"image":"ghcr.io/acme/web"}""")
    assertEquals(listOf(R.string.write_flux_reconcile_effect_tags, R.string.write_flux_suspend_effect_tags), scan.map { it.effect })
    val commit = asked("ImageUpdateAutomation", """{"sourceRef":{"kind":"GitRepository","name":"home"}}""")
    assertEquals(listOf(R.string.write_flux_reconcile_effect_images, R.string.write_flux_suspend_effect_images), commit.map { it.effect })
    assertNull("it clones its repository itself", (commit.first() as FluxWrites.Reconcile).source)
    assertEquals(listOf(R.string.write_flux_resume_effect_tags), asked("ImageRepository", """{"suspend":true}""").map { it.effect })
    assertTrue(asked("ImagePolicy", "{}").isEmpty())
  }

  @Test
  fun aReleaseHasItsRepositoryThenItsChartFetched() = runTest {
    val release = """{"metadata":{"namespace":"media","name":"web"},"spec":{"chart":{"spec":{"sourceRef":{"kind":"HelmRepository","name":"charts","namespace":"flux-system"}}}},"status":{"helmChart":"flux-system/media-web"}}"""
    val web = actions("HelmRelease", FluxPages.HELM, release).first() as FluxWrites.Reconcile
    assertEquals(Ref("HelmChart", "flux-system", "media-web", FluxPages.SOURCE), web.source)
    val chart = json("""{"metadata":{"namespace":"flux-system"},"spec":{"sourceRef":{"kind":"HelmRepository","name":"charts"}}}""")
    val api = Api(mapOf("/media-web" to chart, "/charts" to json("{}")))
    val sent = web.askedAt(now).send(api)
    assertEquals(listOf("charts", "media-web", "HelmRelease"), api.patched.map { it.substringAfterLast('/') })
    assertEquals(2, sent.ahead.size)
    val address = Api(mapOf("/media-web" to chart, "/charts" to json("""{"spec":{"type":"oci"}}""")))
    assertTrue(web.askedAt(now).send(address).ahead.size == 1)
    assertEquals("nothing is fetched of an address", listOf("media-web", "HelmRelease"), address.patched.map { it.substringAfterLast('/') })
  }

  @Test
  fun aSourceThatCannotBeFetchedStopsTheReconcile() = runTest {
    val apps = FluxWrites.Reconcile("/x/apps", "flux-system", "apps", FluxWrites.Of.KUSTOMIZATION, Ref("GitRepository", "flux-system", "home"), at = now)
    suspend fun refusal(api: Api) = runCatching { apps.send(api) }.exceptionOrNull().let { (it as TxtException).txt.en() }
    val failing = Api(mapOf("/home" to json("{}")), after = mapOf("/home" to handled("False", "GitOperationFailed")))
    assertEquals("GitRepository home could not be fetched: GitOperationFailed", refusal(failing))
    assertEquals("its own reconcile was not asked", 1, failing.patched.size)
    val suspended = Api(mapOf("/home" to json("""{"spec":{"suspend":true}}""")))
    assertEquals("GitRepository home is suspended: Flux fetches nothing from it. Resume it, or go on without fetching.", refusal(suspended))
    assertTrue(suspended.patched.isEmpty())
    val slow = Api(mapOf("/home" to json("{}")), after = mapOf("/home" to json("{}")))
    assertTrue(refusal(slow).startsWith("GitRepository home is still being fetched, so nothing was reconciled."))
    assertEquals(1, slow.patched.size)
  }

  @Test
  fun aSourceIsFetchedAgainWhenTheReconcileIsSentAgain() = runTest {
    val apps = FluxWrites.Reconcile("/x/apps", "flux-system", "apps", FluxWrites.Of.KUSTOMIZATION, Ref("GitRepository", "flux-system", "home"), at = now)
    // The first send failed on what the source answered to that mark: it says nothing of a new fetch.
    val failed = mapOf("/home" to handled("False", "GitOperationFailed"))
    val again = Api(failed, after = mapOf("/home" to json("""{"status":{"lastHandledReconcileAt":"2999-01-01T00:00:00Z","conditions":[{"type":"Ready","status":"True"}]}}""")))
    val sent = apps.send(again)
    assertNotEquals(FluxWrites.reconcile(now), sent.ahead.single().body)
    assertEquals("its own mark is the one followed", FluxWrites.reconcile(now), sent.body)
  }

  @Test
  fun aReleaseFluxGaveUpOnIsRetried() {
    val release = """{"metadata":{"namespace":"media","name":"web"},"status":{"conditions":[{"type":"Stalled","status":"True","reason":"RetriesExceeded"},{"type":"Ready","status":"False"}]}}"""
    val retry = actions("HelmRelease", FluxPages.HELM, release).first() as FluxWrites.Reconcile
    assertEquals(R.string.write_flux_retry, retry.label)
    assertTrue(retry.gaveUp)
  }

  @Test
  fun aSourceIsReconciledAndAnAddressIsNot() {
    val git = actions("GitRepository", FluxPages.SOURCE, """{"metadata":{"namespace":"flux-system","name":"home"}}""")
    assertEquals(listOf(R.string.write_flux_reconcile, R.string.write_flux_suspend), git.map { it.label })
    assertTrue("it has no source of its own", git.first().parts.isEmpty())
    assertEquals(listOf(R.string.write_flux_resume), actions("GitRepository", FluxPages.SOURCE, """{"metadata":{"namespace":"flux-system","name":"home"},"spec":{"suspend":true}}""").map { it.label })
    assertTrue(actions("HelmRepository", FluxPages.SOURCE, """{"metadata":{"namespace":"flux-system","name":"charts"},"spec":{"type":"oci"}}""").isEmpty())
  }

  @Test
  fun aResumeSaysWhatItDoesToEachKind() {
    fun said(of: FluxWrites.Of) = FluxWrites.Suspend("/x", "a", "b", of, suspend = false).effect
    assertEquals(R.string.write_flux_resume_effect, said(FluxWrites.Of.KUSTOMIZATION))
    assertEquals(R.string.write_flux_resume_effect_release, said(FluxWrites.Of.RELEASE))
    assertEquals(R.string.write_flux_resume_effect_source, said(FluxWrites.Of.SOURCE))
    assertEquals(R.string.write_flux_resume_effect_images, said(FluxWrites.Of.IMAGE_AUTOMATION))
  }

  @Test
  fun aReconcileIsFollowedUntilFluxHandledItsMark() {
    val follow = FluxWrites.Reconcile("/x", "flux-system", "apps", FluxWrites.Of.KUSTOMIZATION).askedAt(now).follow!!
    val before = json("""{"status":{"lastHandledReconcileAt":"2026-12-24T17:00:00Z","conditions":[{"type":"Ready","status":"False","reason":"BuildFailed"}]}}""")
    assertFalse(follow.taken(before))
    assertNull("the failure is of an earlier attempt", follow.ended(before))
    val running = json("""{"status":{"lastHandledReconcileAt":"2026-12-24T17:00:00Z","conditions":[{"type":"Ready","status":"Unknown","reason":"Progressing"}]}}""")
    assertTrue(follow.taken(running))
    assertNull(follow.ended(running))
    fun end(obj: JsonObject): Triple<String, Boolean, Boolean>? = follow.ended(obj)?.let { e: WriteEnd -> Triple(e.text.en(), e.trouble, e.waits) }
    assertEquals(Triple("Ready at main@4be1a7f", false, false), end(handled("True", more = ""","lastAppliedRevision":"main@sha1:4be1a7f0c2d9"""")))
    assertEquals(Triple("BuildFailed", true, false), end(handled("False", "BuildFailed")))
    assertEquals(Triple("DependencyNotReady", false, true), end(handled("False", "DependencyNotReady")))
    assertEquals(Triple("Fetched main@4be1a7f", false, false), end(handled("True", more = ""","artifact":{"revision":"main@sha1:4be1a7f0c2d9"}""")))
    assertTrue("one asked since was handled", FluxWrites.handled(json("""{"status":{"lastHandledReconcileAt":"2026-12-24T18:00:05Z"}}"""), now))
    assertNull("a suspension has no end to wait for", FluxWrites.Suspend("/x", "a", "b", FluxWrites.Of.SOURCE, suspend = true).askedAt(now).follow)
  }
}
