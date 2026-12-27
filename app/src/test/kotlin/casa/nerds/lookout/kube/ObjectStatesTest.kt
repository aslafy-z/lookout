package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.CertManagerPages
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
  fun theWorstConditionHeadsAnObjectWithNothingElse() {
    assertEquals(Triple("Valid=False", "BadSelector", PageHealth.WARN), custom(conditions(condition("Accepted", "True"), condition("Valid", "False", "BadSelector"))))
    assertEquals(Triple("QuotaReserved=False", "Pending", PageHealth.PENDING), custom(conditions(condition("QuotaReserved", "False", "Pending"))))
    assertEquals(Triple(null, null, null), custom(conditions(condition("Valid", "True"))))
    assertEquals(Triple("Operational", null, null), custom("""{"updateStatus":"operational"}"""))
    assertEquals(Triple("Failed", "bad expression", PageHealth.FAIL), custom("""{"updateStatus":"failed","reason":"bad expression"}"""))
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
  fun aCronJobThatMissedItsRunsAsksForALookUnlessItsLastRunFailed() {
    val status = """{"lastScheduleTime":"2026-12-19T11:00:00Z"}"""
    val last = run("2026-12-19T11:00:00Z", "Complete")
    assertEquals(Triple("Next run in 3 h", "No run for 2 d, one was due 1 d ago", PageHealth.WARN), cron(listOf(last), status = status))
    assertEquals(Triple("Next run in 3 h", "The last run failed", PageHealth.FAIL), cron(listOf(run("2026-12-19T11:00:00Z", "Failed")), status = status))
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
    assertTrue(long.waits)
  }

  @Test
  fun aPodItsSchedulerWroteNothingOnSaysWhichOneItWaitsFor() {
    val pod = waiting("2026-12-22T07:00:00Z").copy(spec = PodSpec(schedulerName = "volcano"), status = PodStatus(phase = "Pending"))
    val state = ObjectStates.pod(pod, emptyList(), now)
    assertEquals(listOf("Pending", "Its scheduler, volcano, has written nothing on it yet"), listOf(state.headline?.en(), state.problem?.en()))
    assertEquals(PageHealth.WARN, state.health)
    val fresh = ObjectStates.pod(pod.copy(metadata = pod.metadata.copy(creationTimestamp = "2026-12-22T07:59:30Z")), emptyList(), now)
    assertEquals(null to PageHealth.PENDING, fresh.problem to fresh.health)
  }

  @Test
  fun aPodAReadinessGateKeepsOutSaysWhichAndAsksForALookOnceNowListsIt() {
    fun pod(since: String) =
      unready(since).let { it.copy(spec = it.spec.copy(readinessGates = listOf(ReadinessGate("example.com/target"))), status = it.status.copy(containerStatuses = listOf(ContainerStatus("app", ready = true)))) }
    val said = "Readiness gate example.com/target not met"
    assertEquals(said, PodTrouble.of(pod("2026-12-22T07:59:30Z"), emptyList())?.en())
    val fresh = ObjectStates.pod(pod("2026-12-22T07:59:30Z"), emptyList(), now)
    assertEquals(said to PageHealth.PENDING, fresh.headline?.en() to fresh.health)
    val long = ObjectStates.pod(pod("2026-12-22T07:00:00Z"), emptyList(), now)
    assertEquals("Not ready for 1 h\n$said" to PageHealth.WARN, long.problem?.en() to long.health)
  }

  @Test
  fun aPodThatKubernetesHasAMachineForSaysWhich() {
    val pod = waiting("2026-12-22T07:59:30Z")
    val made = pod.copy(status = pod.status.copy(nominatedNodeName = "worker-2"))
    val said = "0 of 3 nodes fit: 3 lack cpu\nKubernetes plans to run it on worker-2"
    assertEquals(said, PodTrouble.of(made, emptyList())?.en())
    assertEquals(said, ObjectStates.unscheduled(listOf(made), now)!!.problem?.en())
    assertEquals("0 of 3 nodes fit: 3 lack cpu", PodTrouble.of(pod.copy(status = pod.status.copy(nominatedNodeName = "")), emptyList())?.en())
  }

  @Test
  fun aPodHeldByASchedulingGateSaysByWhich() {
    val conditions = listOf(PodCondition("PodScheduled", "False", "SchedulingGated", "Scheduling is blocked due to non-empty scheduling gates"))
    val gated =
      KubePod(PodMeta(name = "train-0", creationTimestamp = "2026-12-21T07:00:00Z"), PodSpec(schedulingGates = listOf(NamedRef("example.com/queue"), NamedRef("example.com/quota"))), PodStatus(phase = "Pending", conditions = conditions))
    val said = "Held before scheduling by example.com/queue, example.com/quota"
    assertEquals(said, PodTrouble.of(gated, emptyList())?.en())
    val state = ObjectStates.pod(gated, emptyList(), now)
    assertEquals(said to PageHealth.PENDING, state.headline?.en() to state.health)
    val workload = ObjectStates.unscheduled(listOf(gated), now)!!
    assertEquals(said to PageHealth.PENDING, workload.problem?.en() to workload.health)
    assertNull("let in, it may look for a node", PodTrouble.of(gated.copy(spec = PodSpec()), emptyList()))
  }

  @Test
  fun aPodThatNoNodeTakesSaysWhichItAsksFor() {
    fun pod(message: String) =
      KubeClient.json.decodeFromString(
        KubePod.serializer(),
        """{"metadata":{"name":"ai-0","namespace":"ml","creationTimestamp":"2026-12-22T07:00:00Z"},
        "spec":{"nodeSelector":{"gpu":"a100"},"affinity":{"nodeAffinity":{"requiredDuringSchedulingIgnoredDuringExecution":{"nodeSelectorTerms":[{"matchExpressions":[{"key":"zone","operator":"In","values":["a","b"]}]}]}}}},
        "status":{"phase":"Pending","conditions":[{"type":"PodScheduled","status":"False","reason":"Unschedulable","message":"$message"}]}}""",
      )
    val asked = pod("0/3 nodes are available: 3 node(s) didn't match Pod's node affinity/selector.")
    val said = "0 of 3 nodes fit: 3 are not among those it asks for\nIt asks for gpu=a100 · zone in (a, b)"
    assertEquals(said, PodTrouble.of(asked, emptyList())?.en())
    assertEquals("as Now says it", said to PageHealth.WARN, lasting(asked))
    assertEquals("not what keeps it", "0 of 3 nodes fit: 3 lack cpu", PodTrouble.of(pod("0/3 nodes are available: 3 Insufficient cpu."), emptyList())?.en())
  }

  @Test
  fun aPodKeptOffByOtherPodsSaysTheRule() {
    fun said(reason: String) =
      KubeClient.json.decodeFromString(
        KubePod.serializer(),
        """{"metadata":{"name":"web-4","namespace":"shop","labels":{"app":"web"},"creationTimestamp":"2026-12-22T07:00:00Z"},
        "spec":{"affinity":{"podAntiAffinity":{"requiredDuringSchedulingIgnoredDuringExecution":[{"topologyKey":"kubernetes.io/hostname","labelSelector":{"matchLabels":{"app":"web"}}}]},
        "podAffinity":{"requiredDuringSchedulingIgnoredDuringExecution":[{"topologyKey":"topology.kubernetes.io/zone","labelSelector":{"matchLabels":{"app":"cache"}}}]}},
        "topologySpreadConstraints":[{"maxSkew":1,"topologyKey":"topology.kubernetes.io/zone","whenUnsatisfiable":"DoNotSchedule","labelSelector":{"matchLabels":{"app":"web"}}}]},
        "status":{"phase":"Pending","conditions":[{"type":"PodScheduled","status":"False","reason":"Unschedulable","message":"0/3 nodes are available: 3 $reason."}]}}""",
      ).let { PodTrouble.of(it, emptyList())?.en() }
    assertEquals("0 of 3 nodes fit: 3 run a pod it stays away from\nOne per node (app=web)", said("node(s) didn't match pod anti-affinity rules"))
    assertEquals("0 of 3 nodes fit: 3 lack the pod it stays by\nSame zone as app=cache", said("node(s) didn't match pod affinity rules"))
    assertEquals("0 of 3 nodes fit: 3 would break its spread\nSpread by zone, max skew 1", said("node(s) didn't match pod topology spread constraints"))
    assertEquals("not what keeps it", "0 of 3 nodes fit: 3 lack cpu", said("Insufficient cpu"))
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
    val told = listOf(waiting("2026-12-22T07:00:00Z"), unready("2026-12-22T07:00:00Z")).map { ObjectStates.lasting(listOf(it), null, emptyList(), now)?.waits }
    assertEquals("an autoscaler speaks of the first alone", listOf(true, false), told)
    fun onlyWaits(vararg pods: KubePod) = ObjectStates.onlyWaits(pods.toList(), emptyList(), now)
    assertTrue(onlyWaits(waiting("2026-12-22T07:00:00Z")))
    assertFalse("a node on its way does not end the second", onlyWaits(waiting("2026-12-22T07:00:00Z"), unready("2026-12-22T07:00:00Z")))
  }

  @Test
  fun aPodHeldByAnInitContainerThatRunsNamesIt() {
    fun held(started: String, restartPolicy: String? = null) =
      web("Pending").let { pod ->
        val init = listOf(ContainerStatus("fetch", state = ContainerState(terminated = StateTerminated("Completed"))), ContainerStatus("wait-db", state = ContainerState(running = StateRunning(started))))
        val app = listOf(ContainerStatus("web", state = ContainerState(waiting = StateWaiting("PodInitializing"))))
        val spec = pod.spec.copy(initContainers = listOf(ContainerSpec("fetch"), ContainerSpec("wait-db", restartPolicy = restartPolicy)))
        pod.copy(spec = spec, status = pod.status.copy(initContainerStatuses = init, containerStatuses = app))
      }
    val said = "Init container wait-db has run for 1 h: the others start once it ends"
    assertEquals(said to PageHealth.WARN, lasting(held("2026-12-22T07:00:00Z")))
    assertEquals(said, ObjectStates.pod(held("2026-12-22T07:00:00Z"), emptyList(), now).problem?.en())
    assertEquals("it has only begun", "Starting for 2 h" to PageHealth.WARN, lasting(held("2026-12-22T07:55:00Z")))
    assertEquals("a sidecar never ends", "Starting for 2 h" to PageHealth.WARN, lasting(held("2026-12-22T07:00:00Z", restartPolicy = "Always")))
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
  fun aPendingClaimSaysWhatItWaitsFor() {
    val claim = Claim(ClaimMeta("data-db-0", "shop", "2026-12-22T07:58:00Z"), ClaimSpec("fast"), ClaimStatus("Pending"))
    val classes = listOf(StorageClass(ClaimMeta("fast"), "WaitForFirstConsumer"), StorageClass(ClaimMeta("now"), "Immediate"))
    fun pod(owner: String?) = KubePod(PodMeta(name = "db-0", namespace = "shop", ownerReferences = listOfNotNull(owner?.let { OwnerReference(it, "db", controller = true) })))
    fun told(claim: Claim, users: List<KubePod>? = emptyList(), maker: String? = null, read: List<StorageClass>? = classes) =
      ClaimWaits.of(claim, read, users, maker)!!.let { Triple(it.words?.en(), it.noClass, it.remake) }
    fun of(name: String?) = claim.copy(spec = ClaimSpec(name))
    assertEquals(Triple("Waits for its first pod: StorageClass fast makes the volume then", false, true), told(claim))
    assertEquals("Waits for pod db-0 to get a node: its volume is made there", told(claim, listOf(pod(null))).first)
    assertEquals("its provisioner is at work", Triple(null, false, true), told(of("now")))
    assertEquals(Triple("StorageClass slow not found", true, true), told(of("slow")))
    assertEquals("it comes back as it was", Triple("StorageClass slow not found, set by StatefulSet db", true, false), told(of("slow"), listOf(pod("StatefulSet"))))
    assertEquals("StorageClass slow not found, set by Cluster pg", told(of("slow"), maker = "Cluster pg").first)
    assertEquals(Triple("It names no StorageClass, and the cluster has no default one", true, true), told(of(null)))
    val default = classes + StorageClass(ClaimMeta("std", annotations = mapOf("storageclass.kubernetes.io/is-default-class" to "true")))
    assertEquals("it gets the default one", Triple(null, false, true), told(of(null), read = default))
    val old = listOf(StorageClass(ClaimMeta("std", annotations = mapOf("storageclass.beta.kubernetes.io/is-default-class" to "true"))))
    assertEquals("said the old way", Triple(null, false, true), told(of(null), read = old))
    assertEquals("It asks for no StorageClass, so it waits for a volume made by hand", told(of(""), read = null).first)
    assertEquals("the classes were not read", Triple(null, false, true), told(of("slow"), read = null))
    assertNull(ClaimWaits.of(claim.copy(status = ClaimStatus("Bound")), classes, null, null))
    val waits = ObjectStates.unbound(claim, emptyList(), null, now, ClaimWaits.of(claim, classes, emptyList(), null))
    assertEquals("Waits for its first pod: StorageClass fast makes the volume then" to PageHealth.PENDING, waits.problem?.en() to waits.health)
  }

  private fun grows(asked: String, has: String = "20Gi", status: String = "", phase: String = "Bound") =
    ClaimGrowth.of(json("""{"spec":{"resources":{"requests":{"storage":"$asked"}}},"status":{"phase":"$phase","capacity":{"storage":"$has"}$status}}"""))

  @Test
  fun aClaimGrowsWhileItAsksForMoreThanItHas() {
    assertNull(grows("20Gi"))
    assertNull("a driver may give more than was asked", grows("20Gi", has = "21Gi"))
    assertNull("the same size in other words", grows("20480Mi"))
    assertNull("it has no volume yet", grows("40Gi", phase = "Pending"))
    assertEquals(ClaimGrowth("20Gi", "40Gi", onNode = false, refused = false), grows("40Gi"))
    assertEquals(true, grows("40Gi", status = ""","conditions":[{"type":"FileSystemResizePending","status":"True"}]""")?.onNode)
    assertEquals(true, grows("40Gi", status = ""","allocatedResourceStatuses":{"storage":"NodeResizeInProgress"}""")?.onNode)
    assertEquals(true, grows("40Gi", status = ""","allocatedResourceStatuses":{"storage":"ControllerResizeInfeasible"}""")?.refused)
  }

  @Test
  fun aGrowingClaimSaysToWhatAndWhyItDoesNot() {
    val filling = ObjectState(null, raw("Volume 96 % full"), PageHealth.FAIL)
    fun event(reason: String, message: String) = KubeEvent(ObjectMeta(name = reason), ObjectReference("PersistentVolumeClaim", "data", "shop"), reason, message, "Warning", lastTimestamp = "2026-12-22T07:59:00Z")
    fun told(growth: ClaimGrowth?, mounted: Boolean? = true, filling: ObjectState? = null, vararg events: KubeEvent) = ObjectStates.bound(growth, mounted, filling, events.toList())?.let { Triple(it.headline?.en(), it.problem?.en(), it.health) }
    assertEquals(Triple("Growing from 20Gi to 40Gi", null, PageHealth.PENDING), told(grows("40Gi")))
    assertEquals("it is full until it has grown", Triple("Growing from 20Gi to 40Gi", "Volume 96 % full", PageHealth.FAIL), told(grows("40Gi"), filling = filling))
    assertEquals(Triple(null, "Volume 96 % full", PageHealth.FAIL), told(null, filling = filling))
    assertNull(told(null))
    val onNode = grows("40Gi")?.copy(onNode = true)
    assertEquals("Growing from 20Gi to 40Gi", told(onNode)?.first)
    assertEquals("Grows to 40Gi once a pod mounts it", told(onNode, mounted = false)?.first)
    val failed = event("VolumeResizeFailed", "pool is full")
    val waits = event("ExternalExpanding", "waiting for an external controller to expand this PVC")
    assertEquals(Triple("Growing from 20Gi to 40Gi", "VolumeResizeFailed: pool is full", PageHealth.WARN), told(grows("40Gi"), true, null, failed, waits))
    assertEquals(PageHealth.PENDING, told(grows("40Gi"), true, null, waits)?.third)
    assertEquals(Triple("Growing from 20Gi to 40Gi", "The storage driver cannot give it this size.", PageHealth.FAIL), told(grows("40Gi")?.copy(refused = true)))
  }

  @Test
  fun aClaimOfADatabaseGrowsOnTheDatabase() {
    fun owned(api: String, kind: String) = json("""{"metadata":{"name":"pg-main-1","ownerReferences":[{"apiVersion":"$api","kind":"$kind","name":"pg-main","controller":true}]}}""")
    assertEquals(ObjectFacts.Owner("Cluster", "postgresql.cnpg.io", "pg-main"), ClaimGrowth.setBy(owned("postgresql.cnpg.io/v1", "Cluster")))
    assertNull("its template cannot change", ClaimGrowth.setBy(owned("apps/v1", "StatefulSet")))
    assertNull(ClaimGrowth.setBy(owned("v1", "Pod")))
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
