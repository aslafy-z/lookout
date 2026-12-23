package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObjectStatesTest {
  private val now = Instant.parse("2026-12-22T08:00:00Z")

  private fun json(text: String) = KubeClient.json.parseToJsonElement(text) as JsonObject

  /** Headline, problem and health of an object with [status]. */
  private fun custom(status: String) = ObjectStates.custom(json("""{"metadata":{"name":"a"},"status":$status}""")).let { Triple(it.headline?.en(), it.problem?.en(), it.health) }

  private fun conditions(vararg told: String) = """{"conditions":[${told.joinToString(",")}]}"""

  private fun condition(type: String, status: String, reason: String? = null) = """{"type":"$type","status":"$status"${reason?.let { ""","reason":"$it"""" }.orEmpty()}}"""

  @Test
  fun readyDecidesWhereverItsControllerWroteIt() {
    assertEquals(Triple("Not ready", "NoSecret", PageHealth.FAIL), custom(conditions(condition("Synced", "True"), condition("Ready", "False", "NoSecret"))))
    assertEquals(Triple("Ready", null, null), custom(conditions(condition("Synced", "True"), condition("Ready", "True"))))
  }

  @Test
  fun aPhaseThatFailedSaysTheMessageBesideIt() {
    assertEquals(Triple("Failed", "driver: volume is still attached", PageHealth.FAIL), custom("""{"phase":"Failed","message":"driver: volume is still attached","reason":"VolumeFailedDelete"}"""))
    assertEquals(Triple("Failed", "VolumeFailedDelete", PageHealth.FAIL), custom("""{"phase":"Failed","reason":"VolumeFailedDelete"}"""))
  }

  @Test
  fun notReadyWhileItsControllerWorksIsUnderWayAsInTheListOfItsKind() {
    val status = conditions(condition("Ready", "False", "Creating"), condition("Reconciling", "True"))
    assertEquals(Triple("Not ready", "Creating", PageHealth.PENDING), custom(status))
    assertEquals(InstanceHealth.PENDING, CustomKinds.instance(json("""{"metadata":{"name":"a"},"status":$status}""")).health)
  }

  @Test
  fun aConditionNamedAfterAProblemIsTheHeadline() {
    assertEquals(Triple("Degraded", "ReplicaLost", PageHealth.FAIL), custom(conditions(condition("Available", "True"), condition("Degraded", "True", "ReplicaLost"))))
  }

  @Test
  fun whatCouldNotBeAppliedFailsOnThePageAndInTheList() {
    val status = conditions(condition("Synced", "False", "ReconcileError"))
    assertEquals(Triple("Not synced", "ReconcileError", PageHealth.FAIL), custom(status))
    assertEquals(InstanceHealth.FAIL, CustomKinds.instance(json("""{"metadata":{"name":"a"},"status":$status}""")).health)
    assertEquals(Triple("Synced", null, null), custom(conditions(condition("Synced", "True"))))
  }

  @Test
  fun aPhaseHeadsAnObjectWithoutConditionsAndNothingAnEmptyOne() {
    assertEquals(Triple("Failed", null, PageHealth.FAIL), custom("""{"phase":"Failed"}"""))
    assertEquals(Triple("Running", null, null), custom("""{"phase":"Running"}"""))
    assertEquals(Triple(null, null, null), custom("{}"))
  }

  private fun run(created: String, ended: String) = json("""{"metadata":{"creationTimestamp":"$created"},"status":{"conditions":[{"type":"$ended","status":"True"}]}}""")

  private fun cron(jobs: List<JsonObject>, spec: String = "", status: String = "{}") =
    ObjectStates.cronJob(json("""{"spec":{"schedule":"0 11 * * *"$spec},"status":$status}"""), jobs, now).let { Triple(it.headline?.en(), it.problem?.en(), it.health) }

  @Test
  fun aCronJobSaysWhenItRunsNextAndThatItsLastRunFailed() {
    val well = run("2026-12-20T11:00:00Z", "Complete")
    val failed = run("2026-12-21T11:00:00Z", "Failed")
    assertEquals(Triple("Next run in 3 h", null, null), cron(listOf(well)))
    assertEquals(Triple("Next run in 3 h", "The last run failed", PageHealth.FAIL), cron(listOf(well, failed)))
    // A later success is what counts, as on Now; a run under way has not ended.
    assertNull(cron(listOf(failed, run("2026-12-22T07:00:00Z", "Complete"))).third)
    assertEquals(Triple("Running", "The last run failed", PageHealth.FAIL), cron(listOf(failed, json("""{"metadata":{"creationTimestamp":"2026-12-22T07:00:00Z"},"status":{"active":1}}""")), status = """{"active":[{"name":"x"}]}"""))
    assertEquals("Suspended", cron(emptyList(), spec = ""","suspend":true""").first)
  }

  @Test
  fun aCronJobWhoseRunUnderWayKeepsCrashingSaysSo() {
    val job = json("""{"metadata":{"name":"backup-1","namespace":"shop"},"status":{"active":1}}""")
    fun state(jobName: String) =
      ObjectStates.cronJob(
        json("""{"spec":{"schedule":"0 11 * * *"},"status":{"active":[{"name":"backup-1"}]}}"""),
        listOf(job),
        now,
        listOf(KubePod(PodMeta(name = "p", namespace = "shop", ownerReferences = listOf(OwnerReference("Job", jobName, controller = true))), status = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("c", state = ContainerState(waiting = StateWaiting("CrashLoopBackOff"))))))),
      )
    assertEquals("The run under way is failing" to PageHealth.FAIL, state("backup-1").let { it.problem?.en() to it.health })
    assertNull(state("another").health)
  }

  private fun waiting(created: String) =
    KubePod(PodMeta(name = "web-1", creationTimestamp = created), status = PodStatus(phase = "Pending", conditions = listOf(PodCondition("PodScheduled", "False", "Unschedulable", "0/3 nodes are available: 3 Insufficient cpu."))))

  @Test
  fun aWorkloadNoNodeTakesSaysWhyAndAsksForALookOnceNowListsIt() {
    val long = ObjectStates.unscheduled(listOf(waiting("2026-12-22T07:00:00Z")), now)!!
    assertEquals("0/3 nodes are available: 3 Insufficient cpu.", long.problem?.en())
    assertEquals(PageHealth.WARN, long.health)
    assertEquals(PageHealth.PENDING, ObjectStates.unscheduled(listOf(waiting("2026-12-22T07:59:30Z")), now)!!.health)
    assertNull(ObjectStates.unscheduled(listOf(KubePod(status = PodStatus(phase = "Running"))), now))
  }

  @Test
  fun aTroubleGivesItsPageTheSeverityNowGivesIt() {
    // Ends in 2 days, its renewal overdue.
    val certificate = json("""{"metadata":{"name":"tv","creationTimestamp":"2026-01-01T00:00:00Z"},"status":{"notAfter":"2026-12-24T08:00:00Z","renewalTime":"2026-12-01T00:00:00Z","conditions":[{"type":"Ready","status":"True"}]}}""")
    assertEquals(PageHealth.WARN, IntegrationPages.certificate(certificate, now).health)
    val ended = json("""{"metadata":{"name":"tv","creationTimestamp":"2026-01-01T00:00:00Z"},"status":{"notAfter":"2026-12-20T08:00:00Z","conditions":[{"type":"Ready","status":"True"}]}}""")
    assertEquals(PageHealth.FAIL, IntegrationPages.certificate(ended, now).health)
  }
}
