package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The states below are those Argo CD 3.6 wrote on a kind cluster while it synced an app with a PreSync hook and three waves. */
class ArgoProgressTest {

  private val json = Json { ignoreUnknownKeys = true }

  private val asked = Instant.parse("2026-12-08T15:00:00Z")

  private val old = "1111111111111111111111111111111111111111"
  private val new = "2222222222222222222222222222222222222222"

  private fun app(annotations: String = "", reconciledAt: String = "2026-12-08T14:59:00Z", sync: String = "Synced", revision: String = old, operation: String? = null, state: String? = null, resources: String = LIVE, policy: String? = null, health: String = "Healthy", healthSince: String? = null) =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"demo","namespace":"argocd","annotations":{$annotations}},
        ${operation?.let { """"operation":$it,""" }.orEmpty()}${policy?.let { """"spec":{"syncPolicy":$it},""" }.orEmpty()}
        "status":{"reconciledAt":"$reconciledAt","sync":{"status":"$sync","revision":"$revision"},"health":{"status":"$health"${healthSince?.let { ""","lastTransitionTime":"$it"""" }.orEmpty()}},
          "resources":[$resources]${state?.let { ""","operationState":$it""" }.orEmpty()}}}""",
    )

  private val before = app()

  private fun ask(hard: Boolean = false) = ArgoProgress.ask(before, hard, asked)

  private val refreshing = """"argocd.argoproj.io/refresh":"normal""""

  @Test
  fun aRefreshWaitsWhileItsRequestIsOnTheAppAndTheAppWasNotComparedSince() {
    assertEquals(ArgoRefreshState.Waiting, ArgoProgress.refresh(app(annotations = refreshing), ask(), asked.plusSeconds(5)))
    assertTrue(ArgoProgress.inFlight(app(annotations = refreshing), ask(), asked.plusSeconds(5)))
  }

  @Test
  fun aRefreshIsDoneOnceItsRequestLeftTheApp() {
    assertEquals(ArgoRefreshState.Done("Synced", old, changed = false), ArgoProgress.refresh(app(), ask(), asked.plusSeconds(1)))
    assertFalse(ArgoProgress.inFlight(app(), ask(), asked.plusSeconds(1)))
  }

  @Test
  fun aRefreshIsDoneOnceTheAppWasComparedAgainAndSaysWhatChanged() {
    val compared = app(annotations = refreshing, reconciledAt = "2026-12-08T15:00:01Z", sync = "OutOfSync", revision = new)
    assertEquals(ArgoRefreshState.Done("OutOfSync", new, changed = true), ArgoProgress.refresh(compared, ask(hard = true), asked.plusSeconds(2)))
  }

  @Test
  fun aRefreshThatFindsAnAutoSyncAppOutOfSyncWaitsForTheSyncThatFollows() {
    val auto = """{"automated":{"selfHeal":true}}"""
    val ask = ArgoProgress.ask(app(state = DONE, policy = auto), hard = false, asked)
    val done = asked.plusSeconds(2)
    val found = app(reconciledAt = "2026-12-08T15:00:01Z", sync = "OutOfSync", revision = new, state = DONE, policy = auto)
    assertTrue(ArgoProgress.inFlight(found, ask, done, doneAt = done))
    assertTrue(ArgoProgress.inFlight(found, ask, done.plus(ArgoProgress.AUTO_SYNC_WAIT).minusSeconds(1), doneAt = done))
    // No sync came: the page goes back to its poll.
    assertFalse(ArgoProgress.inFlight(found, ask, done.plus(ArgoProgress.AUTO_SYNC_WAIT), doneAt = done))
    // The sync started: it is followed as an operation, and once it ended the wait is over.
    assertTrue(ArgoProgress.inFlight(app(reconciledAt = "2026-12-08T15:00:01Z", sync = "OutOfSync", revision = new, operation = "{}", state = DONE, policy = auto), ask, done, doneAt = done))
    val synced = app(reconciledAt = "2026-12-08T15:00:01Z", sync = "OutOfSync", revision = new, state = WAVE_ONE.replace("Running", "Failed"), policy = auto)
    assertFalse(ArgoProgress.inFlight(synced, ask, done.plusSeconds(5), doneAt = done))
  }

  @Test
  fun aRefreshThatFindsAnAppOutOfSyncWithoutAutoSyncEnds() {
    val done = asked.plusSeconds(2)
    assertFalse(ArgoProgress.inFlight(app(reconciledAt = "2026-12-08T15:00:01Z", sync = "OutOfSync", revision = new), ask(), done, doneAt = done))
    // Argo CD 3 keeps the settings of an auto-sync it turned off.
    val off = """{"automated":{"enabled":false,"selfHeal":true}}"""
    assertFalse(ArgoProgress.inFlight(app(reconciledAt = "2026-12-08T15:00:01Z", sync = "OutOfSync", revision = new, policy = off), ask(), done, doneAt = done))
    // Auto-sync on, but the app is in sync: nothing follows.
    assertFalse(ArgoProgress.inFlight(app(reconciledAt = "2026-12-08T15:00:01Z", policy = """{"automated":{}}"""), ask(), done, doneAt = done))
  }

  @Test
  fun aRefreshThatEndsOnAnErrorSaysWhich() {
    val broken =
      json.decodeFromString(
        ArgoApp.serializer(),
        """{"metadata":{"name":"demo","namespace":"argocd"},"status":{"reconciledAt":"2026-12-08T15:00:02Z","sync":{"status":"Unknown"},
          "conditions":[{"type":"ComparisonError","message":"Failed to load target state"}]}}""",
      )
    assertEquals(ArgoRefreshState.Done("Unknown", null, changed = true, error = "ComparisonError"), ArgoProgress.refresh(broken, ask(), asked.plusSeconds(3)))
  }

  @Test
  fun aRefreshNotDoneAfterTwoMinutesIsLate() {
    assertEquals(ArgoRefreshState.Waiting, ArgoProgress.refresh(app(annotations = refreshing), ask(), asked.plus(ArgoProgress.REFRESH_WAIT).minusSeconds(1)))
    assertEquals(ArgoRefreshState.Late, ArgoProgress.refresh(app(annotations = refreshing), ask(), asked.plus(ArgoProgress.REFRESH_WAIT)))
    assertFalse(ArgoProgress.inFlight(app(annotations = refreshing), ask(), asked.plus(ArgoProgress.REFRESH_WAIT)))
  }

  @Test
  fun anOperationAskedButNotTakenDoesNotTellThePreviousOne() {
    val p = ArgoProgress.sync(app(operation = """{"initiatedBy":{"automated":true},"sync":{}}""", state = DONE))!!
    assertEquals(ArgoOpStage.ASKED, p.stage)
    assertTrue(p.automated)
    assertTrue(p.tasks.isEmpty())
    assertTrue(ArgoProgress.inFlight(app(operation = "{}", state = DONE), null, asked))
  }

  @Test
  fun aPreSyncHookThatRunsIsTheStepAndEveryObjectWaitsByWave() {
    val p = ArgoProgress.sync(app(operation = "{}", state = PRESYNC))!!
    assertEquals(ArgoOpStage.RUNNING, p.stage)
    // The three objects of the app, the namespace the sync created and the hook.
    assertEquals(5, p.total)
    assertEquals(1, p.synced)
    assertEquals("PreSync", p.step)
    assertNull(p.wave)
    assertEquals("waiting for completion of hook batch/Job/migrate", p.message)
    assertEquals(listOf("Job" to ArgoTaskState.RUNNING, "ConfigMap" to ArgoTaskState.WAITING, "Deployment" to ArgoTaskState.WAITING, "Service" to ArgoTaskState.WAITING), p.tasks.map { it.kind to it.state })
    assertEquals(listOf(0L, 0L, 1L, 2L), p.tasks.map { it.wave })
    assertEquals("PreSync", p.tasks.first().hook)
  }

  @Test
  fun aSyncThatAsksBeforeItPrunesWaitsForTheApproval() {
    val waits = WAVE_ONE.replace("waiting for healthy state of apps/Deployment/web", "waiting for pruning confirmation of apps/Deployment/old and 1 more resources")
    val p = ArgoProgress.sync(app(operation = "{}", state = waits))!!
    assertEquals(ArgoOpStage.APPROVAL, p.stage)
    assertTrue(p.stage.running)
    assertEquals("deploy/old and 1 more", p.approval?.asks?.en())
    assertNull("the approval says it", p.message)
    val approved = ArgoProgress.sync(app(annotations = """"argocd.argoproj.io/deletion-approved":"2026-12-08T15:00:00Z"""", operation = "{}", state = waits))!!
    assertEquals(ArgoOpStage.RUNNING, approved.stage)
    assertNull(approved.approval)
    assertNull("Argo CD has not taken it yet", approved.message)
  }

  @Test
  fun theWaveIsTheFurthestOneApplied() {
    val p = ArgoProgress.sync(app(operation = "{}", state = WAVE_ONE))!!
    assertEquals(4, p.synced)
    assertEquals(5, p.total)
    assertNull(p.step)
    assertEquals(1L, p.wave)
    assertEquals(listOf("Service"), p.tasks.map { it.kind })
  }

  @Test
  fun aSyncThatEndedTellsItsRevisionAndNoWave() {
    val p = ArgoProgress.sync(app(state = DONE))!!
    assertEquals(ArgoOpStage.SUCCEEDED, p.stage)
    assertEquals(listOf(new), p.revisions)
    assertEquals(Instant.parse("2026-12-08T14:57:13Z"), p.finishedAt)
    assertEquals(5, p.synced)
    assertNull(p.wave)
    assertFalse(ArgoProgress.inFlight(app(state = DONE), null, asked))
  }

  @Test
  fun aHookThatFailedComesFirst() {
    val failed =
      """{"phase":"Failed","message":"one or more synchronization tasks completed unsuccessfully","startedAt":"2026-12-08T15:00:00Z","finishedAt":"2026-12-08T15:00:31Z",
        "syncResult":{"revision":"$new","resources":[
          {"group":"","kind":"Namespace","name":"demo","status":"Synced","hookPhase":"Running","syncPhase":"PreSync"},
          {"group":"batch","kind":"Job","namespace":"demo","name":"migrate","status":"Synced","hookType":"PreSync","hookPhase":"Failed","syncPhase":"PreSync","message":"Job has reached the specified backoff limit"}]}}"""
    val p = ArgoProgress.sync(app(state = failed))!!
    assertEquals(ArgoOpStage.FAILED, p.stage)
    assertEquals(ArgoTaskState.FAILED, p.tasks.first().state)
    assertEquals("Job has reached the specified backoff limit", p.tasks.first().message)
    assertEquals(1, p.synced)
  }

  @Test
  fun aSyncOfSomeObjectsCountsThoseOnly() {
    val some = """{"phase":"Running","startedAt":"2026-12-08T15:00:00Z","operation":{"sync":{"resources":[{"kind":"Service","name":"web","namespace":"demo"}]}}}"""
    val p = ArgoProgress.sync(app(operation = "{}", state = some))!!
    assertEquals(1, p.total)
    assertEquals(listOf("Service"), p.tasks.map { it.kind })
  }

  @Test
  fun aSyncOfWhatIsOutOfSyncOnlyLeavesTheSyncedOnesOut() {
    val resources = """{"kind":"ConfigMap","namespace":"demo","name":"settings","status":"Synced"},{"kind":"Service","namespace":"demo","name":"web","status":"OutOfSync","syncWave":2},{"kind":"Secret","namespace":"demo","name":"gone","status":"OutOfSync","requiresPruning":true}"""
    val only = """{"phase":"Running","startedAt":"2026-12-08T15:00:00Z","operation":{"sync":{"syncOptions":["ApplyOutOfSyncOnly=true"]}}}"""
    val p = ArgoProgress.sync(app(operation = "{}", state = only, resources = resources))!!
    assertEquals(listOf("Service"), p.tasks.map { it.kind })
    assertEquals(1, p.total)
  }

  @Test
  fun thePageTellsAnEndedOperationOnlyWhenItSawItRun() {
    val ended = app(state = DONE)
    assertNull(ArgoProgress.told(ended, ArgoFollow(), asked))
    val followed = ArgoFollow(followed = Instant.parse("2026-12-08T14:56:28Z"), askedHere = true)
    val told = ArgoProgress.told(ended, followed, asked)!!
    assertEquals(ArgoOpStage.SUCCEEDED, told.sync?.stage)
    assertTrue(told.askedHere)
    val running = ArgoProgress.told(app(operation = "{}", state = PRESYNC), ArgoFollow(), asked)!!
    assertEquals(ArgoOpStage.RUNNING, running.sync?.stage)
    assertFalse(running.askedHere)
  }

  @Test
  fun aSyncThatSucceededTellsTheHealthItLeavesOnceComparedAgain() {
    fun health(app: ArgoApp) = ArgoProgress.told(app, ArgoFollow(followed = Instant.parse("2026-12-08T14:56:28Z"), askedHere = true), asked)!!.health
    // The sync ended at 14:57:13, the app was compared at 14:59.
    assertEquals("Healthy", health(app(state = DONE)))
    assertEquals("Degraded", health(app(state = DONE, health = "Degraded")))
    // Not compared since it ended: the health is the one before the sync, unless what it applied is on its way.
    val before = "2026-12-08T14:56:20Z"
    assertNull(health(app(reconciledAt = before, state = DONE)))
    assertNull(health(app(reconciledAt = before, state = DONE, health = "Degraded")))
    assertEquals("Progressing", health(app(reconciledAt = before, state = DONE, health = "Progressing")))
    assertNull("a sync that runs left nothing yet", ArgoProgress.told(app(operation = "{}", state = PRESYNC, health = "Progressing"), ArgoFollow(), asked)!!.health)
  }

  @Test
  fun aSyncIsToldAsSettlingOnlyWhileThePageFollowsIt() {
    val follow = ArgoFollow(followed = Instant.parse("2026-12-08T14:56:28Z"), askedHere = true)
    fun settling(app: ArgoApp, following: Boolean) = ArgoProgress.told(app, follow, asked, following)!!.settling
    val unsaid = app(reconciledAt = "2026-12-08T14:56:20Z", state = DONE)
    val going = app(state = DONE, health = "Progressing")
    assertTrue(settling(unsaid, following = true))
    assertTrue(settling(going, following = true))
    // Nothing compared the app in time, or it is Progressing for too long: the page is back to its own poll.
    assertFalse(settling(unsaid, following = false))
    assertFalse(settling(going, following = false))
    assertFalse("its health is said", settling(app(state = DONE), following = true))
  }

  @Test
  fun anAppComparedInTheSecondItsSyncEndedIsCompared() {
    val app = app(reconciledAt = "2026-12-08T14:57:13Z", state = DONE)
    assertEquals("Healthy", ArgoProgress.healthAfter(app))
  }

  @Test
  fun anAppOnItsWayIsWatchedAsAListWatchesIt() {
    assertTrue(ArgoProgress.inFlight(app(state = DONE, health = "Progressing"), null, asked))
    assertTrue(ArgoProgress.inFlight(app(state = DONE, health = "Progressing", healthSince = "2026-12-08T14:57:14Z"), null, asked))
    assertFalse("past the grace it is trouble, which each read of the page tells", ArgoProgress.inFlight(app(state = DONE, health = "Progressing", healthSince = "2026-12-08T14:20:00Z"), null, asked))
    assertFalse(ArgoProgress.inFlight(app(state = DONE, health = "Degraded"), null, asked))
  }

  @Test
  fun aRefreshAskedHereIsToldWithoutAnOperation() {
    val told = ArgoProgress.told(app(annotations = refreshing), ArgoFollow(refresh = ask()), asked.plusSeconds(3))!!
    assertNull(told.sync)
    assertEquals(ArgoRefreshState.Waiting, told.refresh)
  }

  @Test
  fun aSyncThatRunsDatesItsStart() {
    assertEquals(Instant.parse("2026-12-08T15:00:00Z"), ArgoProgress.runningSince(app(operation = "{}", state = PRESYNC)))
    assertNull(ArgoProgress.runningSince(app(state = DONE)))
  }

  @Test
  fun aSpanIsToldToTheSecondUnderAnHour() {
    assertEquals("42 s", ArgoProgress.elapsed(Duration.ofSeconds(42)))
    assertEquals("3 min 05 s", ArgoProgress.elapsed(Duration.ofSeconds(185)))
    assertEquals("1 h 12 min", ArgoProgress.elapsed(Duration.ofMinutes(72)))
    assertEquals("0 s", ArgoProgress.elapsed(Duration.ofSeconds(-3)))
  }

  private companion object {
    /** The app's objects: a ConfigMap in wave 0 (Argo CD leaves it out), a Deployment in wave 1, a Service in wave 2, and the hook. */
    const val LIVE =
      """{"kind":"ConfigMap","namespace":"demo","name":"settings","status":"OutOfSync"},
        {"kind":"Service","namespace":"demo","name":"web","status":"OutOfSync","syncWave":2},
        {"group":"apps","kind":"Deployment","namespace":"demo","name":"web","status":"OutOfSync","syncWave":1},
        {"group":"batch","kind":"Job","namespace":"demo","name":"migrate","hook":true,"requiresPruning":true}"""

    const val PRESYNC =
      """{"phase":"Running","message":"waiting for completion of hook batch/Job/migrate","startedAt":"2026-12-08T15:00:00Z","syncResult":{"resources":[
          {"group":"","kind":"Namespace","namespace":"","name":"demo","status":"Synced","hookPhase":"Running","syncPhase":"PreSync","message":"namespace/demo created"},
          {"group":"batch","kind":"Job","namespace":"demo","name":"migrate","status":"Synced","hookType":"PreSync","hookPhase":"Running","syncPhase":"PreSync","message":"job.batch/migrate created"}]}}"""

    const val WAVE_ONE =
      """{"phase":"Running","message":"waiting for healthy state of apps/Deployment/web","startedAt":"2026-12-08T15:00:00Z","syncResult":{"resources":[
          {"group":"","kind":"Namespace","namespace":"","name":"demo","status":"Synced","hookPhase":"Running","syncPhase":"PreSync"},
          {"group":"batch","kind":"Job","namespace":"demo","name":"migrate","status":"Synced","hookType":"PreSync","hookPhase":"Succeeded","syncPhase":"PreSync"},
          {"group":"","kind":"ConfigMap","namespace":"demo","name":"settings","status":"Synced","hookPhase":"Succeeded","syncPhase":"Sync"},
          {"group":"apps","kind":"Deployment","namespace":"demo","name":"web","status":"Synced","hookPhase":"Running","syncPhase":"Sync"}]}}"""

    const val DONE =
      """{"phase":"Succeeded","message":"successfully synced (all tasks run)","startedAt":"2026-12-08T14:56:28Z","finishedAt":"2026-12-08T14:57:13Z",
        "syncResult":{"revision":"2222222222222222222222222222222222222222","resources":[
          {"group":"","kind":"Namespace","namespace":"","name":"demo","status":"Synced","hookPhase":"Running","syncPhase":"PreSync"},
          {"group":"batch","kind":"Job","namespace":"demo","name":"migrate","status":"Synced","hookType":"PreSync","hookPhase":"Succeeded","syncPhase":"PreSync"},
          {"group":"","kind":"ConfigMap","namespace":"demo","name":"settings","status":"Synced","hookPhase":"Succeeded","syncPhase":"Sync"},
          {"group":"apps","kind":"Deployment","namespace":"demo","name":"web","status":"Synced","hookPhase":"Succeeded","syncPhase":"Sync"},
          {"group":"","kind":"Service","namespace":"demo","name":"web","status":"Synced","hookPhase":"Running","syncPhase":"Sync"}]}}"""
  }
}
