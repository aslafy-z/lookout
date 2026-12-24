package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.CertManagerPages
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
    assertEquals("a snapshot", Triple("Not ready", "the pool is full", PageHealth.FAIL), custom("""{"readyToUse":false,"error":{"message":"the pool is full"}}"""))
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

  @Test
  fun aBrokenCronJobBlamesThePodOfTheRunItTells() {
    fun job(name: String, created: String, ended: String?) =
      json("""{"metadata":{"name":"$name","namespace":"shop","creationTimestamp":"$created"},"status":${if (ended == null) """{"active":1}""" else """{"conditions":[{"type":"$ended","status":"True"}]}"""}}""")
    fun pod(job: String, reason: String) =
      KubePod(PodMeta(name = "$job-x", namespace = "shop", ownerReferences = listOf(OwnerReference("Job", job, controller = true))), status = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("c", state = ContainerState(waiting = StateWaiting(reason))))))
    val old = job("backup-1", "2026-12-20T11:00:00Z", "Failed")
    val last = job("backup-2", "2026-12-21T11:00:00Z", "Failed")
    val pods = listOf(pod("backup-1", "CrashLoopBackOff"), pod("backup-2", "CrashLoopBackOff"))
    assertEquals("backup-2-x", ObjectStates.cronJobBlames(listOf(old, last), pods)?.metadata?.name)
    // A run that tried twice is told by its last try.
    fun tried(name: String, created: String) = pod("backup-2", "CrashLoopBackOff").let { it.copy(metadata = it.metadata.copy(name = name, creationTimestamp = created)) }
    val tries = listOf(tried("backup-2-b", "2026-12-21T11:05:00Z"), tried("backup-2-c", "2026-12-21T11:09:00Z"), tried("backup-2-a", "2026-12-21T11:00:00Z"))
    assertEquals("backup-2-c", ObjectStates.cronJobBlames(listOf(old, last), tries)?.metadata?.name)
    // Its pod is gone, or the last run went well: no pod to blame.
    assertNull(ObjectStates.cronJobBlames(listOf(old, last), pods.take(1)))
    assertNull(ObjectStates.cronJobBlames(listOf(old, job("backup-2", "2026-12-21T11:00:00Z", "Complete")), pods))
    // The run under way that fails is the one the page tells.
    assertEquals("backup-3-x", ObjectStates.cronJobBlames(listOf(old, last, job("backup-3", "2026-12-22T07:00:00Z", null)), pods + pod("backup-3", "ImagePullBackOff"))?.metadata?.name)
  }

  private fun waiting(created: String) =
    KubePod(PodMeta(name = "web-1", creationTimestamp = created), status = PodStatus(phase = "Pending", conditions = listOf(PodCondition("PodScheduled", "False", "Unschedulable", "0/3 nodes are available: 3 Insufficient cpu."))))

  @Test
  fun aWorkloadNoNodeTakesSaysWhyAndAsksForALookOnceNowListsIt() {
    val long = ObjectStates.unscheduled(listOf(waiting("2026-12-22T07:00:00Z")), now)!!
    assertEquals("0 of 3 nodes fit: 3 lack cpu", long.problem?.en())
    assertEquals(PageHealth.WARN, long.health)
    assertEquals(PageHealth.PENDING, ObjectStates.unscheduled(listOf(waiting("2026-12-22T07:59:30Z")), now)!!.health)
    assertNull(ObjectStates.unscheduled(listOf(KubePod(status = PodStatus(phase = "Running"))), now))
  }

  private fun web(phase: String, vararg conditions: PodCondition) =
    KubePod(PodMeta(name = "web-1", namespace = "shop", creationTimestamp = "2026-12-22T06:00:00Z"), PodSpec(nodeName = "worker-1"), PodStatus(phase = phase, startTime = "2026-12-22T06:00:00Z", conditions = conditions.toList()))

  private fun unready(since: String) = web("Running", PodCondition("Ready", "False", lastTransitionTime = since))

  private fun lasting(vararg pods: KubePod, count: ReplicaCount? = null, events: List<KubeEvent> = emptyList()) = ObjectStates.lasting(pods.toList(), count, events, now)?.let { it.problem?.en() to it.health }

  @Test
  fun whatLastsAsksForALookAsOnNow() {
    assertEquals("Not ready for 1 h" to PageHealth.WARN, lasting(unready("2026-12-22T07:00:00Z")))
    assertNull("within its grace", lasting(unready("2026-12-22T07:55:00Z")))
    assertEquals("Starting for 2 h" to PageHealth.WARN, lasting(web("Pending")))
    assertEquals("0 of 3 nodes fit: 3 lack cpu" to PageHealth.WARN, lasting(waiting("2026-12-22T07:00:00Z")))
  }

  @Test
  fun aWorkloadShortOfPodsWithACauseHasTheSeverityOfNow() {
    fun deployment(available: Int) =
      Replicas.of("Deployment", json("""{"metadata":{"name":"web","namespace":"shop"},"spec":{"replicas":3},"status":{"availableReplicas":$available,"updatedReplicas":0,"conditions":[{"type":"ReplicaFailure","status":"True","reason":"FailedCreate","message":"exceeded quota: small","lastTransitionTime":"2026-12-22T07:00:00Z"}]}}"""))
    assertEquals("exceeded quota: small" to PageHealth.FAIL, lasting(count = deployment(0)))
    assertEquals("exceeded quota: small" to PageHealth.WARN, lasting(count = deployment(3)))
    assertNull("a pod says why", lasting(unready("2026-12-22T07:59:00Z"), count = deployment(0).copy(workload = unready("2026-12-22T07:59:00Z").workload)))
  }

  @Test
  fun aClaimPendingPastItsGraceAsksForALook() {
    fun claim(created: String) = Claim(ClaimMeta("data", "shop", created), ClaimSpec("fast"), ClaimStatus("Pending"))
    val old = claim("2026-12-21T08:00:00Z")
    assertEquals("its class was not read", PageHealth.PENDING, ObjectStates.pending(old, null, now))
    assertEquals(PageHealth.WARN, ObjectStates.pending(old, listOf(AttentionItem.PendingClaim("shop", "data", "2026-12-21T08:00:00Z", "fast", classMissing = true)), now))
    assertEquals("no class", PageHealth.WARN, ObjectStates.pending(old.copy(spec = ClaimSpec()), null, now))
    assertEquals(PageHealth.PENDING, ObjectStates.pending(claim("2026-12-22T07:58:00Z").copy(spec = ClaimSpec()), null, now))
  }

  @Test
  fun aClaimWithoutItsVolumeSaysWhyInTheWordsOfItsLastWarning() {
    val claim = Claim(ClaimMeta("data", "shop", "2026-12-22T07:58:00Z"), ClaimSpec("fast"), ClaimStatus("Pending"))
    fun event(reason: String, message: String, at: String, type: String = "Warning") =
      KubeEvent(ObjectMeta(name = reason), ObjectReference("PersistentVolumeClaim", "data", "shop"), reason, message, type, lastTimestamp = at)
    fun told(claim: Claim, vararg events: KubeEvent) = ObjectStates.unbound(claim, events.toList(), null, now).let { it.problem?.en() to it.health }
    val refused = event("ProvisioningFailed", "failed to provision volume: pool is full\n", "2026-12-22T07:59:00Z")
    val asked = event("ExternalProvisioning", "Waiting for a volume to be created", "2026-12-22T07:59:30Z", type = "Normal")
    assertEquals("ProvisioningFailed: failed to provision volume: pool is full" to PageHealth.PENDING, told(claim, event("ProvisioningFailed", "timed out", "2026-12-22T07:58:30Z"), refused, asked))
    assertEquals("Not bound: no volume holds this claim yet." to PageHealth.PENDING, told(claim, asked))
    val lost = event("ClaimLost", "Bound claim has lost its PersistentVolume.", "2026-12-22T07:59:00Z")
    assertEquals("ClaimLost: Bound claim has lost its PersistentVolume." to PageHealth.FAIL, told(claim.copy(status = ClaimStatus("Lost")), lost))
    // The cluster forgets its events after an hour.
    assertEquals("Lost: the volume this claim was bound to no longer exists." to PageHealth.FAIL, told(claim.copy(status = ClaimStatus("Lost"))))
  }

  @Test
  fun aTroubleGivesItsPageTheSeverityNowGivesIt() {
    // Ends in 2 days, its renewal overdue.
    val certificate = json("""{"metadata":{"name":"tv","creationTimestamp":"2026-01-01T00:00:00Z"},"status":{"notAfter":"2026-12-24T08:00:00Z","renewalTime":"2026-12-01T00:00:00Z","conditions":[{"type":"Ready","status":"True"}]}}""")
    assertEquals(PageHealth.WARN, CertManagerPages.certificate(certificate, now).health)
    val ended = json("""{"metadata":{"name":"tv","creationTimestamp":"2026-01-01T00:00:00Z"},"status":{"notAfter":"2026-12-20T08:00:00Z","conditions":[{"type":"Ready","status":"True"}]}}""")
    assertEquals(PageHealth.FAIL, CertManagerPages.certificate(ended, now).health)
  }
}
