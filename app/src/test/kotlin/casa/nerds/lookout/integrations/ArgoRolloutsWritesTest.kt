package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoRolloutsWrites.Abort
import casa.nerds.lookout.integrations.ArgoRolloutsWrites.Goes
import casa.nerds.lookout.integrations.ArgoRolloutsWrites.Pause
import casa.nerds.lookout.integrations.ArgoRolloutsWrites.Promote
import casa.nerds.lookout.integrations.ArgoRolloutsWrites.Reach
import casa.nerds.lookout.integrations.ArgoRolloutsWrites.Restart
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import okhttp3.Headers.Companion.headersOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgoRolloutsWritesTest {
  private val path = "/apis/argoproj.io/v1alpha1/namespaces/shop/rollouts/web"

  private val canary = """"canary":{"steps":[{"setWeight":20},{"pause":{}},{"setWeight":50},{"pause":{"duration":"10m"}}]}"""

  private val green = """"blueGreen":{"activeService":"web","autoPromotionEnabled":false}"""

  private fun paused(reason: String) = ""","controllerPause":true,"pauseConditions":[{"reason":"$reason","startTime":"2026-12-24T22:00:00Z"}]"""

  /** A Rollout on its way from the version `old` to [version], unless [stable] is that one, at [step]. */
  private fun text(status: String = "", step: Int = 1, spec: String = "", strategy: String = canary, version: String = "new", stable: String = "old", more: String = "") =
    """{"metadata":{"namespace":"shop","name":"web","generation":4,"resourceVersion":"77"$more},"spec":{"replicas":3,"strategy":{$strategy}$spec},"status":{"observedGeneration":"4","currentPodHash":"$version","stableRS":"$stable","currentStepIndex":$step$status}}"""

  private fun offered(rollout: String): List<ModuleWrite> = IntegrationModules.actions(ArgoRollouts.GROUP, ArgoRollouts.ROLLOUT, Json.parseToJsonElement(rollout).jsonObject, path)

  private fun labels(rollout: String) = offered(rollout).map { it.label }

  private val waits = paused("CanaryPauseStep")
  private val aborted = ""","abort":true"""

  @Test
  fun aRolloutOffersWhatItsUpdateTakes() {
    val promote = R.string.write_rollouts_promote
    val abort = R.string.write_rollouts_abort
    val pause = R.string.write_rollout_pause
    val restart = R.string.write_restart
    assertEquals("waits for a person", listOf(promote, abort, restart), labels(text(waits)))
    assertEquals("goes on by itself later", listOf(promote, abort, pause, restart), labels(text(waits, step = 3)))
    assertEquals("goes on", listOf(abort, pause, restart), labels(text(step = 2)))
    assertEquals("at rest", listOf(pause, restart), labels(text(""","phase":"Healthy"""", step = 4, stable = "new")))
    assertEquals("paused in its spec, at a step that waits too", listOf(R.string.write_rollout_resume), labels(text(waits, spec = ""","paused":true""")))
    assertEquals("aborted", listOf(R.string.write_rollouts_retry, restart), labels(text(aborted, step = 0)))
    val late = ""","conditions":[{"type":"Progressing","status":"False","reason":"ProgressDeadlineExceeded"}]"""
    assertEquals("past its deadline", listOf(abort, restart), labels(text(late)))
    assertEquals("refused", emptyList<Int>(), labels(text(""","conditions":[{"type":"InvalidSpec","status":"True","reason":"InvalidSpec"}]""")))
    assertEquals("being deleted", emptyList<Int>(), labels(text(waits, more = ""","deletionTimestamp":"2026-12-24T22:00:00Z"""")))
    val again = ""","conditions":[{"type":"Progressing","status":"False","reason":"RolloutAborted"}],"abort":false"""
    assertEquals("tried again, which its controller has not taken yet", listOf(restart), labels(text(again, step = 0)))
    assertTrue(IntegrationModules.actions(ArgoRollouts.GROUP, ArgoRollouts.RUN, Json.parseToJsonElement(text(waits)).jsonObject, path).isEmpty())
  }

  private fun promotion(rollout: String) = offered(rollout).filterIsInstance<Promote>().single()

  private fun Promote.said() = listOf(goes, parts.filterIsInstance<WritePart.Names>().singleOrNull()?.line?.en(), parts.filterIsInstance<WritePart.Options>().size)

  @Test
  fun aPromotionSaysWhereItLeads() {
    assertEquals(listOf(Goes.NEXT, "Next step: setWeight 50%", 1), promotion(text(waits)).said())
    assertEquals(listOf(Goes.LAST, null, 0), promotion(text(waits, step = 3)).said())
    assertEquals(listOf(Goes.SWITCH, null, 0), promotion(text(paused("BlueGreenPause"), step = 0, strategy = green)).said())
    assertEquals("an analysis beside the steps", listOf(Goes.ON, null, 1), promotion(text(paused("InconclusiveAnalysisRun"), step = 2)).said())
    val full = promotion(text(waits)).parts.filterIsInstance<WritePart.Options>().single().options.single().toggled as Promote
    assertEquals(listOf(R.string.write_rollouts_promote_full_effect, true), listOf(full.effect, full.full))
    assertEquals(listOf(Goes.NEXT, null, 1), full.said())
  }

  @Test
  fun aSwitchThatComesByItselfIsPromotedInFull() = runTest {
    for (enabled in listOf("", ""","autoPromotionEnabled":true""")) {
      val at = text(paused("BlueGreenPause"), step = 0, strategy = """"blueGreen":{"activeService":"web","autoPromotionSeconds":600$enabled}""")
      val promote = promotion(at)
      assertEquals(listOf(Goes.SWITCH, null, 0), promote.said())
      assertEquals(R.string.write_rollouts_promote_full_effect, promote.effect)
      assertEquals("""PATCH /status {"metadata":{"resourceVersion":"77"},"status":{"promoteFull":true}}""", sent(promote, at))
    }
    val byHand = text(paused("BlueGreenPause"), step = 0, strategy = green)
    assertEquals("""PATCH /status {"metadata":{"resourceVersion":"77"},"status":{"pauseConditions":null}}""", sent(promotion(byHand), byHand))
  }

  @Test
  fun aPauseSaysWhatItDoesNotHold() {
    fun effect(strategy: String) = offered(text(step = 2, strategy = strategy)).filterIsInstance<Pause>().single().effect
    assertEquals(listOf(R.string.write_rollouts_pause_effect, R.string.write_rollouts_pause_green_effect), listOf(effect(canary), effect(green)))
  }

  private fun restart(rollout: String) = offered(rollout).filterIsInstance<Restart>().singleOrNull()

  @Test
  fun aRestartSaysHowManyPodsItStopsAtOnce() {
    fun said(strategy: String, available: Int = 3) =
      restart(text(""","availableReplicas":$available""", strategy = strategy, stable = "new"))!!.let { listOf(it.reach, it.parts.filterIsInstance<WritePart.Names>().singleOrNull()?.line?.en()) }
    assertEquals("a quarter of 3 is none", listOf(Reach.TURNS, "At most 1 pod at a time"), said(canary))
    assertEquals(listOf(Reach.TURNS, "At most 2 pods at a time"), said(""""canary":{"maxUnavailable":"70%"}"""))
    assertEquals(listOf(Reach.ALL, null), said(""""blueGreen":{"activeService":"web","maxUnavailable":3}"""))
    assertEquals("more than it has", listOf(Reach.ALL, null), said(""""canary":{"maxUnavailable":5}"""))
    assertEquals("one is not ready", listOf(Reach.NONE, null), said(canary, available = 2))
    assertEquals(listOf(Reach.TURNS, "At most 2 pods at a time"), said(""""canary":{"maxUnavailable":2}""", available = 2))
  }

  @Test
  fun aRestartIsAskedOnceAtATime() {
    val asked = ""","restartAt":"2026-12-24T23:00:00Z""""
    assertNull("not over", restart(text(spec = asked)))
    assertNull("not over, after an earlier one", restart(text(""","restartedAt":"2026-12-20T23:00:00Z"""", spec = asked)))
    assertEquals("over", false, restart(text(""","restartedAt":"2026-12-24T23:00:00Z"""", spec = asked, stable = "new"))?.seldom)
    assertEquals("an update brings new pods itself", true, restart(text())?.seldom)
  }

  @Test
  fun aRestartIsOfThePodsMadeBefore() = runTest {
    assertEquals("""{"spec":{"restartAt":"2026-12-25T08:00:07Z"}}""", ArgoRolloutsWrites.restart(Instant.parse("2026-12-25T08:00:07.913Z")))
    val request = sent(restart(text())!!, text()).orEmpty()
    assertTrue(request, Regex("""PATCH  \{"spec":\{"restartAt":"[-0-9]+T[0-9:]+Z"}}""").matches(request))
    // The time of the server, not that of a phone that is late.
    server.dispatcher = { asked -> MockResponse(headers = if (asked.url.encodedPath == "/version") headersOf("Date", "Fri, 01 Jan 2100 10:00:00 GMT") else headersOf(), body = "{}") }
    val done = KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(restart(text())!!, dryRun = false)
    assertEquals("""{"spec":{"restartAt":"2100-01-01T10:00:00Z"}}""", done.body)
  }

  private val server = FakeServer()

  /** What [action] sends of its own to a cluster that holds [rollout]; null when it is refused as one that moved on. */
  private suspend fun sent(action: ModuleWrite, rollout: String): String? {
    server.dispatcher = { request -> MockResponse(body = if (request.method == "GET") rollout else "{}") }
    val done = runCatching { KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(action, dryRun = false) }
    val refusal = done.exceptionOrNull()
    if (refusal != null) {
      assertEquals("The update moved on since this page was read: nothing was sent.", (refusal as TxtException).txt.en())
      return null
    }
    return done.getOrThrow().let { "${it.method} ${it.path.removePrefix(path)} ${it.body}" }
  }

  @Test
  fun aPromotionEndsThePauseItsPageShowed() = runTest {
    val at = text(waits)
    val promote = promotion(at)
    assertEquals("""PATCH /status {"metadata":{"resourceVersion":"77"},"status":{"pauseConditions":null}}""", sent(promote, at))
    assertEquals("""PATCH /status {"metadata":{"resourceVersion":"77"},"status":{"promoteFull":true}}""", sent(promote.copy(full = true), at))
    val unsure = text(paused("InconclusiveAnalysisRun") + ""","canary":{"currentStepAnalysisRunStatus":{"name":"a","status":"Inconclusive"}}""", step = 2)
    assertEquals("the step that could not say is passed", """PATCH /status {"metadata":{"resourceVersion":"77"},"status":{"pauseConditions":null,"controllerPause":false,"currentStepIndex":3}}""", sent(promotion(unsure), unsure))
    assertNull("another step", sent(promote, text(waits, step = 3)))
    assertNull("another version", sent(promote, text(waits, version = "newer")))
    assertNull("the same step of a later try", sent(promote, text(waits.replace("22:00", "23:00"))))
    assertNull("no pause any more", sent(promote, text()))
  }

  @Test
  fun anAbortAndARetryAreOfTheVersionOfTheirPage() = runTest {
    val going = text(step = 2)
    val stopped = text(aborted, step = 0)
    val abort = offered(going).filterIsInstance<Abort>().single()
    val retry = offered(stopped).filterIsInstance<Abort>().single()
    assertEquals("""PATCH /status {"status":{"abort":true}}""", sent(abort, going))
    assertEquals("its steps go on meanwhile", """PATCH /status {"status":{"abort":true}}""", sent(abort, text(waits, step = 3)))
    assertEquals("""PATCH /status {"status":{"abort":false}}""", sent(retry, stopped))
    assertNull("already aborted", sent(abort, stopped))
    assertNull("ended", sent(abort, text(step = 4, stable = "new")))
    assertNull("another version", sent(abort, text(version = "newer")))
    assertNull("already tried again", sent(retry, going))
  }

  @Test
  fun aPauseIsOfItsSpec() = runTest {
    val pause = offered(text(step = 2)).filterIsInstance<Pause>().single()
    assertEquals("""PATCH  {"spec":{"paused":true}}""", sent(pause, text()))
    assertEquals("""PATCH  {"spec":{"paused":false}}""", sent(pause.copy(pause = false), text()))
    assertEquals(listOf(true, "paused", true), listOf(pause.heldInGit, pause.specField, pause.seldom))
  }
}
