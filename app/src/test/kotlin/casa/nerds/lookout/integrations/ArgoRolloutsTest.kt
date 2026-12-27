package casa.nerds.lookout.integrations

import casa.nerds.lookout.integrations.ArgoRollouts.Phase
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.en
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgoRolloutsTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  private val samples = Json.parseToJsonElement(File("src/test/resources/argo-rollouts/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun condition(type: String, status: String, reason: String = "", message: String = "", at: String = "2026-12-24T23:00:00Z") =
    """{"type":"$type","status":"$status","reason":"$reason","message":"$message","lastTransitionTime":"$at"}"""

  /** A Rollout of 3 pods on its way from the version `old` to `new`, unless [status] says otherwise. */
  private fun rollout(vararg conditions: String, status: String = "", spec: String = "", strategy: String = """"canary":{"steps":[{"setWeight":20},{"pause":{}}]}""", available: Int = 3, stable: String = "old", more: String = "", made: String = "2026-12-01T09:00:00Z") =
    json(
      """{"metadata":{"namespace":"shop","name":"web","generation":4,"creationTimestamp":"$made"$more},"spec":{"replicas":3,"selector":{"matchLabels":{"app":"web"}},"strategy":{$strategy}$spec},""" +
        """"status":{"observedGeneration":"4","currentPodHash":"new","stableRS":"$stable","availableReplicas":$available,"conditions":[${conditions.joinToString()}]$status}}"""
    )

  private fun pause(reason: String) = ""","phase":"Paused","controllerPause":true,"pauseConditions":[{"reason":"$reason","startTime":"2026-12-24T23:30:00Z"}]"""

  private val aborted = condition("Progressing", "False", "RolloutAborted", "Rollout aborted update to revision 12: Metric \\\"success-rate\\\" assessed Failed due to failed (2) > failureLimit (1)")
  private val late = condition("Progressing", "False", "ProgressDeadlineExceeded", "ReplicaSet \\\"web-new\\\" has timed out progressing.")
  private val refused = condition("InvalidSpec", "True", "InvalidSpec", "The Rollout \\\"web\\\" is invalid: spec.strategy.canary.canaryService: Invalid value")

  private fun at(obj: JsonObject) = ArgoRollouts.standing(obj).let { listOf(it.phase, it.why?.en(), it.since?.toString(), it.until?.toString()) }

  @Test
  fun aRolloutSaysWhereItsUpdateIs() {
    assertEquals(listOf(Phase.DONE, null, null, null), at(rollout(status = ""","phase":"Healthy"""", stable = "new")))
    assertEquals(listOf(Phase.MOVING, "more replicas need to be updated", null, null), at(rollout(status = ""","phase":"Progressing","message":"more replicas need to be updated"""")))
    assertEquals(listOf(Phase.ABORTED, "Metric \"success-rate\" assessed Failed due to failed (2) > failureLimit (1)", "2026-12-24T22:50:00Z", null), at(rollout(aborted, status = ""","phase":"Degraded","abort":true,"abortedAt":"2026-12-24T22:50:00Z"""")))
    assertEquals("stopped by a person", listOf(Phase.ABORTED, null, "2026-12-24T23:00:00Z", null), at(rollout(condition("Progressing", "False", "RolloutAborted", "Rollout aborted update to revision 12"), status = ""","phase":"Degraded"""")))
    assertEquals(listOf(Phase.FAILED, "ReplicaSet \"web-new\" has timed out progressing.", "2026-12-24T23:00:00Z", null), at(rollout(late, status = ""","phase":"Degraded"""")))
    assertEquals(listOf(Phase.REFUSED, "spec.strategy.canary.canaryService: Invalid value", "2026-12-24T23:00:00Z", null), at(rollout(refused, status = ""","phase":"Degraded"""")))
    assertEquals(listOf(Phase.STOPPED, null, null, null), at(rollout(spec = ""","paused":true""", status = ""","phase":"Paused","message":"manually paused"""")))
  }

  /** Its status is about the spec before until its controller has seen the new one. */
  @Test
  fun aSpecItsControllerHasNotSeenIsUnderWay() {
    assertEquals(Phase.MOVING, ArgoRollouts.standing(json(rollout(aborted).toString().replace("\"observedGeneration\":\"4\"", "\"observedGeneration\":\"3\""))).phase)
    assertEquals("a hash, from an old controller", Phase.ABORTED, ArgoRollouts.standing(json(rollout(aborted).toString().replace("\"observedGeneration\":\"4\"", "\"observedGeneration\":\"5b7d9\""))).phase)
  }

  @Test
  fun anUpdateJustPromotedOrOfItsDeploymentIsUnderWay() {
    val promoted = rollout(status = ""","phase":"Paused","message":"CanaryPauseStep","controllerPause":true,"pauseConditions":null""")
    assertEquals(Phase.MOVING, ArgoRollouts.standing(promoted).phase)
    fun ofDeployment(seen: Int) = rollout(aborted, status = ""","workloadObservedGeneration":"$seen"""", more = ""","annotations":{"rollout.argoproj.io/workload-generation":"8"}""")
    assertEquals(listOf(Phase.MOVING, Phase.ABORTED), listOf(7, 8).map { ArgoRollouts.standing(ofDeployment(it)).phase })
  }

  @Test
  fun aPauseWaitsForAPersonOrForItsTime() {
    val since = "2026-12-24T23:30:00Z"
    fun canary(step: String) = rollout(status = pause("CanaryPauseStep"), strategy = """"canary":{"steps":[{"pause":$step},{"setWeight":50}]}""")
    fun green(more: String) = rollout(status = pause("BlueGreenPause"), strategy = """"blueGreen":{"activeService":"web"$more}""")
    assertEquals(listOf(Phase.WAITS, null, since, null), at(canary("{}")))
    assertEquals(listOf(Phase.PAUSED, null, since, "2026-12-25T00:30:00Z"), at(canary("""{"duration":"1h"}""")))
    assertEquals("a number of seconds", listOf(Phase.PAUSED, null, since, "2026-12-24T23:40:00Z"), at(canary("""{"duration":600}""")))
    assertEquals("the same as text", listOf(Phase.PAUSED, null, since, "2026-12-24T23:40:00Z"), at(canary("""{"duration":"600"}""")))
    assertEquals(listOf(Phase.WAITS, null, since, null), at(green(""","autoPromotionEnabled":false""")))
    assertEquals("its seconds are not used then", listOf(Phase.WAITS, null, since, null), at(green(""","autoPromotionEnabled":false,"autoPromotionSeconds":60""")))
    assertEquals(listOf(Phase.PAUSED, null, since, "2026-12-24T23:31:00Z"), at(green(""","autoPromotionSeconds":60""")))
    assertEquals(listOf(Phase.WAITS, "An analysis could not say whether the new version is good", since, null), at(rollout(status = pause("InconclusiveAnalysisRun"))))
  }

  /** A controller before 1.0 writes no phase. */
  @Test
  fun aRolloutWithoutAPhaseIsReadFromItsReplicas() {
    assertEquals(Phase.DONE, ArgoRollouts.standing(rollout(status = ""","updatedReplicas":3""", stable = "new")).phase)
    assertEquals(Phase.MOVING, ArgoRollouts.standing(rollout(status = ""","updatedReplicas":2""", stable = "new")).phase)
    assertEquals(Phase.MOVING, ArgoRollouts.standing(rollout(status = ""","updatedReplicas":3""")).phase)
  }

  @Test
  fun nowTellsTheRolloutsThatDoNotGoOn() {
    val gone = rollout(aborted, more = ""","deletionTimestamp":"2026-12-24T23:00:00Z"""")
    val young = rollout(refused, made = "2026-12-24T23:58:00Z")
    val calm = listOf(rollout(status = ""","phase":"Healthy"""", stable = "new"), rollout(status = ""","phase":"Progressing""""), rollout(spec = ""","paused":true"""))
    val items = ArgoRolloutsModule.problems(calm + listOf(gone, young, rollout(late, available = 0), rollout(aborted), rollout(refused), samples.getValue("Rollout")), now)
    assertEquals(
      listOf(
        listOf("Rollout failed", "2026-12-24T23:00:00Z", "ReplicaSet \"web-new\" has timed out progressing.", true, Reason.FAILING),
        listOf("Waits to be promoted", "2026-12-24T22:00:00Z", "Step 7 of 7 · 50% to the new version", false, Reason.APPROVAL),
        listOf("Update aborted", "2026-12-24T23:00:00Z", "Metric \"success-rate\" assessed Failed due to failed (2) > failureLimit (1)", false, Reason.DEGRADED),
        listOf("Its controller refuses its spec", "2026-12-24T23:00:00Z", "spec.strategy.canary.canaryService: Invalid value", false, Reason.CONFIG),
      ),
      items.map { listOf(it.event?.said?.en(), it.event?.at, it.message.en(), it.failing, it.trouble) },
    )
  }

  @Test
  fun nowTellsTheUpdatesUnderWayAndThoseJustDone() {
    val moving = rollout(status = ""","phase":"Progressing","currentStepIndex":0,"duration":{"rolloutStartedAt":"2026-12-24T23:50:00Z"}""")
    val scaling = rollout(status = ""","phase":"Progressing"""", stable = "new")
    val item = ArgoRolloutsModule.underWay(listOf(moving, scaling, samples.getValue("Rollout")), now).single()
    assertEquals(listOf("Rolling out · Step 1 of 2 · 20% to the new version", "2026-12-24T23:50:00Z", true, false), listOf(item.message.en(), item.event?.at, item.underWay, item.failing))
    val done = rollout(condition("Completed", "True", at = "2026-12-24T23:55:00Z"), stable = "new")
    val old = rollout(condition("Completed", "True", at = "2026-12-01T09:00:00Z"), stable = "new")
    val change = ArgoRolloutsModule.changes(listOf(done, old, moving, samples.getValue("Rollout")), now).single()
    assertEquals(listOf("Rollout", "shop", "web", "Rollout · new version in place", "2026-12-24T23:55:00Z"), listOf(change.kind, change.namespace, change.name, change.said.en(), change.at.toString()))
  }

  private val asked = CopyOnWriteArrayList<String>()
  private val server = FakeServer()
  private val kube by lazy { KubeClient(server.url("").toString().trimEnd('/'), server.client) }

  private fun read(obj: JsonObject) = runBlocking { withTimeout(10_000) { ArgoRolloutsModule.page(PageObject(ArgoRollouts.GROUP, ArgoRollouts.ROLLOUT, "shop", "shop") { obj }, kube) { _, _ -> "v1alpha1" } } }

  private fun set(hash: String, revision: Int, asked: Int, ready: Int, image: String, owner: String = "r1") =
    """{"metadata":{"name":"shop-$hash","labels":{"rollouts-pod-template-hash":"$hash"},"annotations":{"rollout.argoproj.io/revision":"$revision"},"ownerReferences":[{"uid":"$owner"}]},
      "spec":{"replicas":$asked,"template":{"spec":{"containers":[{"name":"shop","image":"registry.example.com/shop/web:$image"}]}}},"status":{"readyReplicas":$ready}}"""

  @Test
  fun thePageOfARolloutShowsItsVersionsAndSteps() {
    val sets = listOf(set("5c8bd7f6b9", 11, 5, 5, "2.3.1"), set("66f5c9d8b7", 10, 0, 0, "2.3.0"), set("7d9f4b6c58", 12, 3, 2, "2.4.0"), set("6b8c7d9f55", 9, 1, 1, "2.2.0"), set("9z", 1, 1, 1, "1.0.0", owner = "other"))
    server.dispatcher = { request ->
      asked += "${request.url.encodedPath} ${request.url.queryParameter("labelSelector")}"
      MockResponse(code = 200, body = if (request.url.encodedPath.endsWith("replicasets")) """{"items":[${sets.joinToString()}]}""" else """{"items":[]}""")
    }
    val page = read(samples.getValue("Rollout"))
    val said = page?.en()
    assertEquals(setOf("/apis/apps/v1/namespaces/shop/replicasets app=shop,rollouts-pod-template-hash", "/api/v1/namespaces/shop/pods app=shop,rollouts-pod-template-hash"), asked.toSet())
    assertEquals(listOf("Waits to be promoted", null), listOf(said?.headline, said?.problem))
    assertEquals(PageHealth.WARN, page?.health)
    assertEquals(listOf("7/7" to "step", "50%" to "to the new version", "6/5" to "pods ready"), said?.stats?.map { it.value to it.label })
    assertEquals(
      listOf(
        listOf("shop-7d9f4b6c58", "new · revision 12 · 2 of 3 ready", null, "registry.example.com/shop/web:2.4.0"),
        listOf("shop-5c8bd7f6b9", "stable · revision 11 · 5 of 5 ready", true, "registry.example.com/shop/web:2.3.1"),
        listOf("shop-6b8c7d9f55", "old · revision 9 · 1 of 1 ready", true, "registry.example.com/shop/web:2.2.0"),
      ),
      said?.entries?.map { listOf(it.title, it.detail, it.ok, it.lines) },
    )
    val lists = said?.lists.orEmpty().toMap()
    assertEquals(
      listOf("1. setWeight 20%" to "done", "2. pause 600s" to "done", "3. analysis success-rate" to "done", "4. setCanaryScale 50%" to "done", "5. setHeaderRoute beta" to "done", "6. setWeight 50%" to "done", "7. pause" to "now"),
      lists["Steps"]?.map { it.title to it.detail?.substringBefore(" · ") },
    )
    assertEquals(listOf(listOf("shop-7d9f4b6c58-12-2", "Successful · for this step", true), listOf("shop-7d9f4b6c58-12", "Running · all along the update", null)), lists["Analyses"]?.map { listOf(it.title, it.detail, it.ok) })
    assertEquals(listOf("stable Service" to Ref("Service", "shop", "shop"), "canary Service" to Ref("Service", "shop", "shop-canary")), said?.links)
    assertEquals(listOf("canary · 7 steps · argoproj-labs/gatewayAPI"), page?.details?.map { it.second.en() })
  }

  @Test
  fun aRolloutWhoseVersionsAreNotReadSaysSo() {
    server.dispatcher = { MockResponse(code = 403, body = "{}") }
    val page = read(samples.getValue("Rollout"))
    assertTrue(page?.failed != null && page.podsRefused != null)
    assertEquals(listOf(null, 0), listOf(page?.empty, page?.entries?.size))
  }

  @Test
  fun aRestartIsToldUntilItIsOver() {
    fun page(at: String, done: String? = null) =
      ArgoRollouts.rollout(rollout(status = ""","phase":"Healthy"""" + done?.let { ""","restartedAt":"$it"""" }.orEmpty(), spec = ""","restartAt":"$at"""", stable = "new"), now)
    fun KindPage.restarts() = listOf(rows, details).map { side -> side.en().filter { "estart" in it.first }.map { "${it.first}: ${it.second.substringBefore(" · ")}" } }
    assertEquals(listOf(listOf("Restart: Asked 3 min ago, under way"), emptyList()), page("2026-12-24T23:57:00Z").restarts())
    assertEquals(listOf(listOf("Restart: Asked 3 min ago, under way"), listOf("Last restart: 4 d ago")), page("2026-12-24T23:57:00Z", done = "2026-12-21T00:00:00Z").restarts())
    assertEquals(listOf(emptyList(), listOf("Last restart: 3 min ago")), page("2026-12-24T23:57:00Z", done = "2026-12-24T23:57:00Z").restarts())
    assertEquals("planned", listOf(listOf("Restart: in 2 h"), emptyList()), page("2026-12-25T02:00:00Z").restarts())
  }

  @Test
  fun aRolloutAtRestShowsNoStep() {
    val page = ArgoRollouts.rollout(rollout(status = ""","phase":"Healthy","currentStepIndex":2,"readyReplicas":3""", stable = "new"), now)
    assertEquals(listOf("3/3" to "pods ready"), page.en().stats.map { it.value to it.label })
    assertEquals(listOf("Healthy", null, emptyList<Any>()), listOf(page.en().headline, page.health, page.lists))
    val stopped = ArgoRollouts.rollout(rollout(aborted, status = ""","phase":"Degraded","abort":true,"readyReplicas":3"""), now)
    assertEquals(PageHealth.WARN, stopped.health)
    assertEquals(listOf("3/3" to "pods ready"), stopped.en().stats.map { it.value to it.label })
    assertEquals(PageHealth.FAIL, ArgoRollouts.rollout(rollout(aborted, available = 0), now).health)
    assertEquals("Paused", ArgoRollouts.rollout(rollout(spec = ""","paused":true""", status = ""","phase":"Paused","currentStepIndex":0"""), now).en().headline)
  }

  @Test
  fun theShareOfTheNewVersionIsOutOfTheWholeTraffic() {
    fun share(step: Int, steps: String = """{"setWeight":20},{"setWeight":50}""", routing: String = "", status: String = "") =
      ArgoRollouts.place(rollout(status = ""","phase":"Progressing","currentStepIndex":$step$status""", strategy = """"canary":{"steps":[$steps]$routing}"""))?.en()
    assertEquals(listOf("Step 1 of 2 · 20% to the new version", "Step 2 of 2 · 50% to the new version"), listOf(share(0), share(1)))
    assertEquals("past its last step", "Step 2 of 2 · 100% to the new version", share(2))
    val routing = ""","trafficRouting":{"maxTrafficWeight":1000}"""
    assertEquals(listOf("Step 1 of 2 · 0.5% to the new version", "Step 2 of 2 · 5% to the new version", "Step 2 of 2 · 100% to the new version"), listOf(0, 1, 2).map { share(it, """{"setWeight":5},{"setWeight":50}""", routing) })
    assertEquals("as the router says", "Step 2 of 2 · 25% to the new version", share(1, routing = routing, status = ""","canary":{"weights":{"canary":{"weight":250}}}"""))
    val page = ArgoRollouts.rollout(rollout(status = ""","phase":"Progressing","currentStepIndex":0""", strategy = """"canary":{"steps":[{"setWeight":50}]$routing}"""), now).en()
    assertEquals(listOf("1. setWeight 5%"), page.lists.toMap()["Steps"]?.map { it.title })
  }

  @Test
  fun aVersionWithoutPodsAndAMetricThatDoesNotCountHaveNoMark() {
    val sets = listOf(set("new", 12, 0, 0, "2.4.0"), set("old", 11, 3, 3, "2.3.1")).map { json(it) }
    val page = ArgoRollouts.rollout(rollout(aborted, status = ""","phase":"Degraded","abort":true"""), now, sets, null)
    assertEquals(listOf("new · revision 12 · no pod" to null, "stable · revision 11 · 3 of 3 ready" to true), page.en().entries.map { it.detail to it.ok })
    fun measured(phase: String, dry: Boolean) =
      ArgoRollouts.analysis(json("""{"spec":{"metrics":[{"name":"a"}]},"status":{"metricResults":[{"name":"a","phase":"$phase","dryRun":$dry}]}}"""), now).entries.single().let { it.ok to it.look }
    assertEquals(listOf(false to false, null to false), listOf(false, true).map { measured("Failed", it) })
    assertEquals(listOf(null to true, null to false), listOf(false, true).map { measured("Inconclusive", it) })
    assertEquals(true to false, measured("Successful", dry = true))
  }

  /** Go quotes the address of a request that failed, with its query. */
  @Test
  fun anAddressInAMessageStopsAtItsHost() {
    fun said(message: String) = ArgoRollouts.analysis(json("""{"status":{"phase":"Error","message":${JsonPrimitive(message)}}}"""), now).en().problem
    assertEquals("Get \"https://ci.example.com/…\": dial tcp: lookup ci.example.com: no such host", said("Get \"https://ci.example.com/check?key=k3y\": dial tcp: lookup ci.example.com: no such host"))
    assertEquals("parse \"https://ci.example.com/…\": invalid character", said("parse \"https://ci.example.com/a b?key=k3y\": invalid character"))
    assertEquals("Post \"http://metrics:9090\": EOF", said("Post \"http://web:k3y@metrics:9090\": EOF"))
    assertEquals("see https://ci.example.com/… for more", said("see https://ci.example.com?key=k3y for more"))
    val stopped = rollout(condition("Progressing", "False", "RolloutAborted", "Rollout aborted update to revision 12: Get \\\"https://ci.example.com/check?key=k3y\\\": EOF"))
    assertEquals("Get \"https://ci.example.com/…\": EOF", ArgoRolloutsModule.problems(listOf(stopped), now).single().message.en())
  }

  @Test
  fun aRolloutMayTakeItsPodsFromADeployment() {
    fun linked(ref: String) = ArgoRollouts.rollout(rollout(spec = ""","workloadRef":{$ref}"""), now).en().links
    assertEquals(listOf("deployment" to Ref("Deployment", "shop", "web")), linked(""""apiVersion":"apps/v1","kind":"Deployment","name":"web""""))
    assertEquals(emptyList<Any>(), linked(""""kind":"Deployment""""))
  }

  @Test
  fun anAnalysisSaysWhatItMeasured() {
    val page = ArgoRollouts.analysis(samples.getValue("AnalysisRun"), now)
    val said = page.en()
    assertEquals(listOf("Failed", "Metric \"success-rate\" assessed Failed due to failed (2) > failureLimit (1)", PageHealth.FAIL), listOf(said.headline, said.problem, page.health))
    assertEquals(
      listOf(
        listOf("success-rate", "Failed · 1 good · 2 failed", false, null),
        listOf("smoke", "Error · dry run · 5 in error", null, "received non 2xx response code: 503"),
        listOf("latency", "Inconclusive · 1 inconclusive", null, null),
      ),
      said.entries.map { listOf(it.title, it.detail, it.ok, it.lines) },
    )
    assertEquals(
      listOf("Last value" to "[0.88]", "Good when" to "result[0] >= 0.95", "Failed when" to "result[0] < 0.9", "Measured every" to "2m", "Provider" to "prometheus", "Query" to "sum(rate(requests_total{code!~\"5..\"}[2m])) / sum(rate(requests_total[2m]))"),
      said.entries.first().more,
    )
    assertTrue("the arguments by their names", ("Arguments" to "service, token") in said.rows)
    for (secret in listOf("k3y", "t0ken", "shop-canary")) assertTrue(secret, secret !in said.toString())
    assertEquals(PageHealth.PENDING, ArgoRollouts.analysis(json("""{"status":{"phase":"Running"}}"""), now).health)
    assertNull(ArgoRollouts.analysis(json("""{"status":{"phase":"Successful"}}"""), now).health)
  }

  @Test
  fun aTemplateSaysWhatItMeasuresAndTheTemplatesItAdds() {
    val said = ArgoRollouts.template(samples.getValue("AnalysisTemplate")).en()
    assertEquals(listOf("success-rate" to "prometheus"), said.entries.map { it.title to it.detail })
    assertEquals(listOf("template" to Ref("ClusterAnalysisTemplate", null, "errors", "argoproj.io"), "template" to Ref("AnalysisTemplate", "shop", "latency", "argoproj.io")), said.links)
  }
}
