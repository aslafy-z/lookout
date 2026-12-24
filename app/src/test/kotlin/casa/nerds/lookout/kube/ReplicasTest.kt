package casa.nerds.lookout.kube

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Workloads short of pods with no pod to blame, from what a kind cluster answered
 * (`src/test/resources/replicas/`): a ResourceQuota of two pods under a Deployment of three
 * (`web`), a Deployment naming a missing ServiceAccount (`nosa`) and a StatefulSet of two (`db`).
 */
class ReplicasTest {
  private fun text(name: String) = javaClass.getResource("/replicas/$name")!!.readText()

  private fun conditions(name: String) = KubeClient.json.decodeFromString(WorkloadConditions.serializer(), text(name)).status.conditions

  private val events = KubeClient.json.decodeFromString(EventList.serializer(), text("events.json")).items

  /** When the ReplicaSets first failed to create a pod, in every fixture. */
  private val failed = Instant.parse("2026-12-07T22:34:57Z")

  private val web = WorkloadRef("Deployment", "nr-replicas", "web")
  private val nosa = WorkloadRef("Deployment", "nr-replicas", "nosa")
  private val db = WorkloadRef("StatefulSet", "nr-replicas", "db")

  private fun counts() =
    listOf(
      ReplicaCount(web, 3, 2, conditions("deployment-quota.json")),
      ReplicaCount(nosa, 2, 0, conditions("deployment-no-sa.json")),
      ReplicaCount(db, 2, 0),
    )

  private fun pod(name: String, workload: WorkloadRef, ready: Boolean = true, waiting: String? = null): KubePod {
    val owner = if (workload.kind == "Deployment") OwnerReference(kind = "ReplicaSet", name = "${workload.name}-69dfd6dd4", controller = true) else OwnerReference(kind = workload.kind, name = workload.name, controller = true)
    return KubePod(
      PodMeta(name = name, namespace = workload.namespace, labels = if (workload.kind == "Deployment") mapOf("pod-template-hash" to "69dfd6dd4") else emptyMap(), ownerReferences = listOf(owner)),
      PodSpec(nodeName = "lookout-control-plane"),
      PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus(name = "c", ready = ready, state = ContainerState(waiting = waiting?.let { StateWaiting(it) })))),
    )
  }

  private val running = listOf(pod("web-69dfd6dd4-9jgw9", web), pod("web-69dfd6dd4-cbtms", web))

  private fun items(at: Instant, pods: List<KubePod> = running, counts: List<ReplicaCount> = counts()) =
    Attention.shortWorkloads(counts, pods, EventFold.lastWorkloadWarnings(events), at).map { it as AttentionItem.ShortWorkload }

  @Test
  fun aTableLineGivesWhatEachKindWantsAndHas() {
    val deployments = Replicas.parse("Deployment", text("deployments-table.json"))
    assertEquals(listOf(ReplicaCount(nosa, 2, 0, updated = 0), ReplicaCount(web, 3, 2, updated = 2)), deployments)
    assertEquals(listOf(ReplicaCount(db, 2, 0)), Replicas.parse("StatefulSet", text("statefulsets-table.json")))
    val daemonSets = Replicas.parse("DaemonSet", text("daemonsets-table.json"))
    assertEquals(listOf("kube-system/kindnet", "kube-system/kube-proxy", "logging/vlagent", "rollout/slow-agent"), daemonSets.map { "${it.workload.namespace}/${it.workload.name}" })
    assertTrue(daemonSets.none { it.short })
  }

  @Test
  fun eachShortWorkloadSaysWhatKeepsItShortPastTheGrace() {
    val items = items(failed.plusSeconds(6 * 60))
    assertEquals(listOf("nosa", "db", "web"), items.map { it.workload.name })
    val (noAccount, set, quota) = items
    assertEquals("error looking up service account nr-replicas/missing: serviceaccount \"missing\" not found", noAccount.cause)
    assertEquals("exceeded quota: two-pods, requested: pods=1, used: pods=2, limited: pods=2", quota.cause)
    assertEquals("exceeded quota: two-pods, requested: pods=1, used: pods=2, limited: pods=2", set.cause)
    assertEquals(failed.toString(), quota.since)
  }

  @Test
  fun noneAvailableIsBrokenFewerThanWantedIsALook() {
    val items = items(failed.plusSeconds(6 * 60)).associateBy { it.workload.name }
    assertEquals(Severity.FAIL, items.getValue("nosa").severity)
    assertEquals(Severity.WARN, items.getValue("web").severity)
    assertEquals(2 to 3, items.getValue("web").let { it.available to it.desired })
  }

  @Test
  fun withinTheGraceNothingIsListed() {
    assertEquals(emptyList<AttentionItem>(), items(failed.plusSeconds(4 * 60)))
  }

  @Test
  fun aPodInTroubleTellsItsWorkloadAlone() {
    val crashing = running + pod("web-69dfd6dd4-x6md6", web, ready = false, waiting = "CrashLoopBackOff")
    assertEquals(listOf("nosa", "db"), items(failed.plusSeconds(6 * 60), crashing).map { it.workload.name })
    // A pod still starting will be told on its own once it is late.
    val starting = running + pod("db-0", db, ready = false)
    assertEquals(listOf("nosa", "web"), items(failed.plusSeconds(6 * 60), starting).map { it.workload.name })
  }

  @Test
  fun aWarningLastSeenLongAgoSaysNothingOfTheWorkloadNow() {
    // The StatefulSet's warning last fired at 22:36:19.
    assertEquals(listOf("nosa", "web"), items(Instant.parse("2026-12-07T23:10:00Z")).map { it.workload.name })
  }

  @Test
  fun shortWithNothingSaidIsNotListed() {
    val rolling = listOf(ReplicaCount(web, 3, 2), ReplicaCount(WorkloadRef("StatefulSet", "nr-replicas", "cache"), 3, 1))
    assertEquals(emptyList<AttentionItem>(), items(failed.plusSeconds(3600), counts = rolling))
  }

  @Test
  fun aRolloutPastItsDeadlineIsListedAtOnce() {
    val deadline = WorkloadCondition("Progressing", "False", "ProgressDeadlineExceeded", "ReplicaSet \"api-5d8\" has timed out progressing.", "2026-12-07T22:40:00Z")
    val api = WorkloadRef("Deployment", "nr-replicas", "api")
    val item = items(Instant.parse("2026-12-07T22:40:30Z"), counts = listOf(ReplicaCount(api, 2, 1, listOf(deadline)))).single()
    assertEquals("ReplicaSet \"api-5d8\" has timed out progressing.", item.cause)
  }

  @Test
  fun aWorkloadThatHasWhatItWantsIsNeverListed() {
    assertEquals(emptyList<AttentionItem>(), items(failed.plusSeconds(3600), counts = listOf(ReplicaCount(web, 2, 2, conditions("deployment-quota.json")))))
  }

  @Test
  fun warningsAboutPodsOfGeneratedNamesDateFromTheFirst() {
    // A DaemonSet names its pods as a ReplicaSet does: each failure is an event of its own.
    val rs = events.single { it.involvedObject.kind == "ReplicaSet" && it.count == 15 }
    val newest = rs.copy(involvedObject = rs.involvedObject.copy(kind = "DaemonSet", name = "agent"))
    val oldest = newest.copy(metadata = newest.metadata.copy(uid = "older"), firstTimestamp = "2026-12-07T22:20:00Z", lastTimestamp = "2026-12-07T22:20:00Z", count = 1)
    val set = WorkloadRef("DaemonSet", "nr-replicas", "agent")
    assertEquals(Instant.parse("2026-12-07T22:20:00Z"), EventFold.lastWorkloadWarnings(listOf(newest, oldest)).getValue(set).firstSeen)
  }

  @Test
  fun aRolloutThatCannotMakeItsPodsIsToldWhileTheOldOnesServe() {
    fun rollout(vararg conditions: WorkloadCondition) = listOf(ReplicaCount(web, 3, 3, conditions.toList(), updated = 0))
    val refused = WorkloadCondition("ReplicaFailure", "True", "FailedCreate", "admission webhook \"policy\" denied the request", failed.toString())
    val item = items(failed.plusSeconds(6 * 60), counts = rollout(refused)).single()
    assertEquals(listOf<Any?>(3, 3, 0, Severity.WARN), listOf(item.available, item.desired, item.updated, item.severity))
    assertEquals("under way", emptyList<Any>(), items(failed.plusSeconds(6 * 60), counts = rollout()))
    assertEquals("whole", emptyList<Any>(), items(failed.plusSeconds(6 * 60), counts = listOf(ReplicaCount(web, 3, 3, listOf(refused), updated = 3))))
  }

  @Test
  fun aReplicaSetIsCountedOnlyWhenNoControllerOwnsIt() {
    // From the kind cluster: `alone` was applied on its own, `slow-web-5fb9ffddb4` is a Deployment's.
    assertEquals(listOf(ReplicaCount(WorkloadRef("ReplicaSet", "rollout", "alone"), 1, 1)), Replicas.parse("ReplicaSet", text("replicasets-table.json")))
  }

  @Test
  fun aReplicaSetOfItsOwnShortOfPodsSaysWhyFromItsWarnings() {
    val alone = WorkloadRef("ReplicaSet", "nr-replicas", "alone")
    // The quota event of the Deployment's ReplicaSet, as the same failure of one created by hand.
    val quota = events.single { it.involvedObject.kind == "ReplicaSet" && it.involvedObject.name == "nosa-6d99d8cf8" }
    val warnings = EventFold.lastWorkloadWarnings(listOf(quota.copy(involvedObject = quota.involvedObject.copy(name = "alone"))))
    val item = Attention.shortWorkloads(listOf(ReplicaCount(alone, 2, 0)), emptyList(), warnings, failed.plusSeconds(6 * 60)).single() as AttentionItem.ShortWorkload
    assertEquals(alone, item.workload)
    assertEquals(Replicas.cause(quota.message!!), item.cause)
    assertEquals(Severity.FAIL, item.severity)
  }

  @Test
  fun theCauseDropsWhatOnlyRepeatsItsObject() {
    assertEquals("admission webhook \"deny.example.com\" denied the request: no", Replicas.cause("Error creating: admission webhook \"deny.example.com\" denied the request: no"))
    assertEquals("exceeded quota: q", Replicas.cause("(combined from similar events): Error creating: pods \"web-6f9-abc\" is forbidden: exceeded quota: q"))
    assertEquals("exceeded quota: q", Replicas.cause("create Pod db-0 in StatefulSet db failed error: pods \"db-0\" is forbidden: exceeded quota: q\nmore"))
  }

  @Test
  fun aRefusedClaimOfAStatefulSetLeadsWithItsNameAndWhy() {
    val why = "exceeded quota: disks, requested: requests.storage=10Gi, used: requests.storage=95Gi, limited: requests.storage=100Gi"
    val refused = "persistentvolumeclaims \"data-db-0\" is forbidden: $why"
    // The controller warns of the claim, then of the pod it is for.
    assertEquals("data-db-0: $why", Replicas.cause("create Claim data-db-0 for Pod db-0 in StatefulSet db failed error: $refused"))
    assertEquals("data-db-0: $why", Replicas.cause("create Pod db-0 in StatefulSet db failed error: failed to create PVC data-db-0: $refused"))
    assertEquals("data-db-0: $why", Replicas.cause("(combined from similar events): update Pod db-0 in StatefulSet db failed error: failed to create PVC data-db-0: $refused"))
    assertEquals("data-db-0: denied by policy", Replicas.cause("create Claim data-db-0 for Pod db-0 in StatefulSet db failed error: denied by policy"))
  }

  @Test
  fun severalRefusedClaimsLeadWithTheFirst() {
    assertEquals(
      "data-db-0: exceeded quota: q, failed to create PVC wal-db-0: persistentvolumeclaims \"wal-db-0\" is forbidden: exceeded quota: q",
      Replicas.cause(
        "create Pod db-0 in StatefulSet db failed error: [failed to create PVC data-db-0: persistentvolumeclaims \"data-db-0\" is forbidden: exceeded quota: q, failed to create PVC wal-db-0: persistentvolumeclaims \"wal-db-0\" is forbidden: exceeded quota: q]"
      ),
    )
  }
}
