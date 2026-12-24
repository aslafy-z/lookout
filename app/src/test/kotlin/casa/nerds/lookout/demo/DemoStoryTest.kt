package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoFollow
import casa.nerds.lookout.integrations.ArgoLists
import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.ArgoOpStage
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.ArgoRefreshState
import casa.nerds.lookout.integrations.ArgoWrites
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.kube.WatchEvent
import casa.nerds.lookout.kube.WriteAction
import java.io.File
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The day of the on-call journey (`demo_story`): one crash loop under a Degraded app, and the one change each road plays. */
class DemoStoryTest {

  private val data = listOf("src/main/assets/demo/cluster.json", "app/src/main/assets/demo/cluster.json").map(::File).first { it.exists() }.inputStream().use(DemoData::read)
  private val now = data.capturedAt.plus(Duration.ofHours(3))

  /** The nanoseconds the story counts its sync in. */
  private var tick = 0L

  private fun story(road: DemoStory.Road) = DemoStory(road) { tick }

  private fun after(step: Duration) {
    tick += step.toNanos()
  }

  private fun cluster(story: DemoStory) = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(data, clock = { now }, story = { story }) })

  private suspend fun media(kube: KubeClient): ArgoApp = Integrations.argoApps(kube, "v1alpha1").first { it.metadata.name == DemoStory.APP }

  private suspend fun failing(kube: KubeClient): List<String> = kube.podSummaries().filter { it.state == PodState.FAIL || it.state == PodState.PENDING }.map { it.name }

  private fun JsonObject.text(vararg keys: String): String? = (keys.fold<String, Any?>(this) { node, key -> (node as? JsonObject)?.get(key) } as? JsonPrimitive)?.content

  @Test
  fun oneWorkloadCrashesUnderADegradedAppSinceItsLastSync() = runBlocking {
    for (road in DemoStory.Road.entries) {
      val kube = cluster(story(road))
      assertEquals(1, failing(kube).size)
      assertTrue(failing(kube).single().startsWith(DemoStory.WORKLOAD))
      val apps = Integrations.argoApps(kube, "v1alpha1")
      assertEquals(listOf(DemoStory.APP to "Degraded"), ArgoModule.problems(ArgoLists(apps), now).map { it.name to it.trouble })
      val app = apps.first { it.metadata.name == DemoStory.APP }
      // The sync that broke it is minutes old, the one before days.
      val history = Argo.history(app)
      assertEquals(listOf(87L, 86L), history.map { it.id })
      val synced = java.time.Instant.parse(history.first().deployedAt)
      assertTrue(Duration.between(synced, now) in Duration.ofMinutes(5)..Duration.ofMinutes(30))
      assertEquals(road == DemoStory.Road.REVERT, app.autoSync)
      // The Deployment is at its second revision, with the ReplicaSet of the first still there, empty.
      val deployment = kube.raw("/apis/apps/v1/namespaces/media/deployments/${DemoStory.WORKLOAD}")
      assertEquals("2", deployment.text("metadata", "annotations", "deployment.kubernetes.io/revision"))
      val sets = (kube.raw("/apis/apps/v1/namespaces/media/replicasets")["items"] as JsonArray).map { it as JsonObject }.filter { it.text("metadata", "name").orEmpty().startsWith(DemoStory.WORKLOAD) }
      assertEquals(setOf("1", "2"), sets.map { it.text("metadata", "annotations", "deployment.kubernetes.io/revision") }.toSet())
      assertEquals("0", sets.first { it.text("metadata", "name") == DemoStory.WORKING_SET }.text("spec", "replicas"))
    }
  }

  @Test
  fun aRollbackIsPlayedAndLeavesTheAppOutOfSync() = runBlocking {
    val story = story(DemoStory.Road.ROLLBACK)
    val kube = cluster(story)
    val entry = Argo.history(media(kube)).first { it.id == 86L }
    val rollback = ArgoWrites.Rollback(DemoStory.APP_NAMESPACE, DemoStory.APP, entry.id, entry.revision.orEmpty())
    // The dry run is answered and changes nothing.
    assertTrue(kube.writes.apply(rollback, dryRun = true).body.orEmpty().contains(entry.revision.orEmpty()))
    assertNull(story.playedAt)
    assertEquals(1, failing(kube).size)
    // No other change is taken, on the story day either.
    assertEquals(403, (runCatching { kube.writes.apply(WriteAction.Restart("Deployment", "media", "jellyfin"), dryRun = false) }.exceptionOrNull() as KubeApiException).code)
    kube.writes.apply(rollback, dryRun = false)
    assertEquals(now, story.playedAt)
    // The sync runs, started from Lookout: the first wave is applied, and the workload is as it was.
    assertEquals(DemoStory.Step.APPLYING, story.step())
    ArgoProgress.sync(media(kube))!!.let { sync ->
      assertEquals(ArgoOpStage.RUNNING, sync.stage)
      assertFalse(sync.automated)
      assertEquals(4 to 15, sync.synced to sync.total)
      assertEquals(listOf(entry.revision), sync.revisions)
    }
    assertTrue(failing(kube).single().startsWith("${DemoStory.WORKLOAD}-7d"))
    after(DemoStory.APPLYING)
    // The second wave is applied: the pod of the image that worked is being created, and the history waits.
    assertEquals(listOf(DemoStory.RUNNING_POD), failing(kube))
    media(kube).let { syncing ->
      assertTrue(syncing.busy)
      assertEquals("Progressing", syncing.health)
      assertEquals(87L, Argo.history(syncing).first().id)
      val sync = ArgoProgress.sync(syncing)!!
      assertEquals(13 to 15, sync.synced to sync.total)
      assertEquals(1L, sync.wave)
      assertEquals("waiting for healthy state of apps/Deployment/${DemoStory.WORKLOAD}", sync.message)
    }
    assertEquals("1", kube.raw("/apis/apps/v1/namespaces/media/deployments/${DemoStory.WORKLOAD}").text("status", "unavailableReplicas"))
    after(DemoStory.WAITING)
    assertEquals(DemoStory.Step.DONE, story.step())
    ArgoProgress.sync(media(kube))!!.let { sync ->
      assertEquals(ArgoOpStage.SUCCEEDED, sync.stage)
      assertEquals(15 to 15, sync.synced to sync.total)
      assertEquals(DemoStory.APPLYING + DemoStory.WAITING, Duration.between(sync.startedAt, sync.finishedAt))
    }
    assertTrue(failing(kube).isEmpty())
    assertEquals(PodState.OK, kube.podSummaries(namespace = "media").first { it.name == DemoStory.RUNNING_POD }.state)
    val app = media(kube)
    assertEquals("OutOfSync" to "Healthy", app.sync to app.health)
    // Compared again after its sync, as Argo CD does: the page tells how the sync left it.
    assertEquals("Healthy", ArgoProgress.told(app, ArgoFollow(followed = ArgoProgress.sync(app)!!.startedAt), now)!!.health)
    assertFalse(app.busy)
    assertEquals(listOf(88L to entry.revision, 87L to Argo.history(app)[1].revision), Argo.history(app).take(2).map { it.id to it.revision })
    assertEquals(now.toString(), Argo.history(app).first().deployedAt)
    assertEquals(listOf(DemoStory.APP to "OutOfSync"), ArgoModule.problems(ArgoLists(Integrations.argoApps(kube, "v1alpha1")), now).map { it.name to it.trouble })
    val deployment = kube.raw("/apis/apps/v1/namespaces/media/deployments/${DemoStory.WORKLOAD}")
    assertEquals("1", deployment.text("status", "readyReplicas"))
    assertFalse(deployment.toString().contains("-cuda"))
    // Played once: the same request is refused after.
    assertEquals(403, (runCatching { kube.writes.apply(rollback, dryRun = false) }.exceptionOrNull() as KubeApiException).code)
  }

  @Test
  fun aRefreshAfterTheRevertIsPlayedAndLeavesNothingToDo() = runBlocking {
    val story = story(DemoStory.Road.REVERT)
    val kube = cluster(story)
    // With auto-sync on the rollback is not the road: it is refused as Argo CD refuses it, and nothing is played.
    val entry = Argo.history(media(kube)).first { it.id == 86L }
    assertNotNull(runCatching { kube.writes.apply(ArgoWrites.Rollback(DemoStory.APP_NAMESPACE, DemoStory.APP, entry.id, entry.revision.orEmpty()), dryRun = true) }.exceptionOrNull())
    kube.writes.apply(ArgoWrites.Refresh(DemoStory.APP_NAMESPACE, DemoStory.APP, hard = false), dryRun = true)
    assertNull(story.playedAt)
    val ask = ArgoProgress.ask(media(kube), hard = false, now)
    kube.writes.apply(ArgoWrites.Refresh(DemoStory.APP_NAMESPACE, DemoStory.APP, hard = false), dryRun = false)
    // The refresh is asked: its annotation is on the app until the controller has compared it.
    assertEquals(ArgoRefreshState.Waiting, ArgoProgress.refresh(media(kube), ask, now))
    assertFalse(media(kube).busy)
    after(DemoStory.REFRESHING)
    assertEquals(ArgoRefreshState.Done("OutOfSync", DemoStory.REVERT, changed = true), ArgoProgress.refresh(media(kube), ask, now))
    assertFalse(media(kube).busy)
    after(DemoStory.COMPARED)
    // Auto-sync takes it from there.
    ArgoProgress.sync(media(kube))!!.let { sync ->
      assertEquals(ArgoOpStage.RUNNING, sync.stage)
      assertTrue(sync.automated)
      assertEquals(4 to 15, sync.synced to sync.total)
    }
    after(DemoStory.APPLYING)
    assertEquals(13, ArgoProgress.sync(media(kube))!!.synced)
    assertEquals(listOf(DemoStory.RUNNING_POD), failing(kube))
    after(DemoStory.WAITING)
    assertEquals(ArgoOpStage.SUCCEEDED, ArgoProgress.sync(media(kube))!!.stage)
    assertEquals(listOf(DemoStory.REVERT), ArgoProgress.sync(media(kube))!!.revisions)
    assertTrue(failing(kube).isEmpty())
    val apps = Integrations.argoApps(kube, "v1alpha1")
    assertTrue(ArgoModule.problems(ArgoLists(apps), now).isEmpty())
    val app = apps.first { it.metadata.name == DemoStory.APP }
    assertEquals("Synced" to "Healthy", app.sync to app.health)
    assertEquals(88L to DemoStory.REVERT, Argo.history(app).first().let { it.id to it.revision })
    // The sync is the newest of what changed lately.
    assertEquals(DemoStory.APP, ArgoModule.synced(apps, now).maxBy { it.at }.name)
  }

  @Test
  fun aWatchOfTheAppTellsEachStep() = runBlocking {
    val story = story(DemoStory.Road.REVERT)
    val kube = cluster(story)
    val path = "/apis/argoproj.io/v1alpha1/namespaces/${DemoStory.APP_NAMESPACE}/applications?fieldSelector=metadata.name%3D${DemoStory.APP}"
    val told = mutableListOf<String?>()
    val watching = launch(Dispatchers.IO) { kube.watch(path, "1", JsonObject.serializer()).collect { if (it is WatchEvent.Modified) told += it.obj.text("status", "operationState", "phase") + "/" + it.obj.text("status", "sync", "status") } }
    // The watch is open before the change is played.
    delay(500)
    for (step in listOf(Duration.ZERO, DemoStory.REFRESHING, DemoStory.COMPARED, DemoStory.APPLYING, DemoStory.WAITING)) {
      val before = told.size
      if (step.isZero) kube.writes.apply(ArgoWrites.Refresh(DemoStory.APP_NAMESPACE, DemoStory.APP, hard = false), dryRun = false) else after(step)
      withTimeout(5_000) { while (told.size == before) delay(50) }
    }
    watching.cancelAndJoin()
    // The refresh asked, the app compared, the two waves of the sync, its end.
    assertEquals(listOf("Succeeded/Synced", "Succeeded/OutOfSync", "Running/OutOfSync", "Running/Synced", "Succeeded/Synced"), told)
  }

  @Test
  fun theMockForgeHoldsTheRepositoryAndTheCommitsOfTheApp() = runBlocking {
    val script = listOf("../dev/demo/forge/forge.js", "dev/demo/forge/forge.js").map(::File).first { it.exists() }.readText()
    val app = media(cluster(story(DemoStory.Road.REVERT)))
    val (bad, good) = Argo.history(app).map { it.revision }
    assertTrue(script.contains("const BAD = \"$bad\";"))
    assertTrue(script.contains("const GOOD = \"$good\";"))
    assertTrue(script.contains("const REVERT = \"${DemoStory.REVERT}\";"))
    // The page Lookout opens for the app's source is the forge's repository.
    assertEquals("https://forge.example/homelab/gitops", Argo.web(app.spec.source!!, app.status.sync.revision))
    assertTrue(script.contains("const REPO = \"/homelab/gitops\";"))
  }

  @Test
  fun withoutAStoryTheDemoIsAsCaptured() = runBlocking {
    val kube = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(data, clock = { now }) })
    assertEquals("Progressing", media(kube).health)
    assertNull(DemoStory.of("anything else"))
    assertEquals(DemoStory.Road.REVERT, DemoStory.of("revert")?.road)
  }
}
