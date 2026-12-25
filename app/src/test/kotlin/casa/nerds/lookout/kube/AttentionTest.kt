package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.CertManagerLists
import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.CloudNativePgModule
import casa.nerds.lookout.integrations.Databases
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionTest {

  private val now = Instant.parse("2026-12-04T14:06:00Z")

  private fun pod(
    name: String,
    rs: String? = "immich-ml-7f9c",
    hash: String? = "7f9c",
    waiting: String? = null,
    restarts: Int = 0,
    unschedulable: Boolean = false,
    created: String = "2026-12-04T13:00:00Z",
  ) =
    KubePod(
      metadata =
        PodMeta(
          name = name,
          namespace = "media",
          labels = listOfNotNull(hash?.let { "pod-template-hash" to it }).toMap(),
          ownerReferences = listOfNotNull(rs?.let { OwnerReference(kind = "ReplicaSet", name = it, controller = true) }),
          creationTimestamp = created,
        ),
      status =
        PodStatus(
          phase = if (unschedulable) "Pending" else "Running",
          conditions = if (unschedulable) listOf(PodCondition("PodScheduled", "False", "Unschedulable", "0/6 nodes are available")) else emptyList(),
          containerStatuses =
            listOf(ContainerStatus(name = "main", restartCount = restarts, state = ContainerState(waiting = waiting?.let { StateWaiting(it) }))),
        ),
    )

  @Test
  fun groupsCrashingPodsUnderTheirDeployment() {
    val items =
      Attention.items(
        listOf(pod("a", waiting = "CrashLoopBackOff", restarts = 4), pod("b", waiting = "CrashLoopBackOff", restarts = 3), pod("c")),
        emptyList(),
        now,
      )
    val item = items.single() as AttentionItem.FailingWorkload
    assertEquals(WorkloadRef("Deployment", "media", "immich-ml"), item.workload)
    assertEquals(7, item.restarts)
    assertEquals(listOf("a", "b"), item.pods.map { it.metadata.name })
  }

  @Test
  fun theWorkloadThatBrokeLastComesFirst() {
    fun crashing(name: String, created: String, restarts: Int, ended: String) =
      pod(name, rs = null, hash = null, waiting = "CrashLoopBackOff", restarts = restarts, created = created).let { p ->
        p.copy(status = p.status.copy(containerStatuses = p.status.containerStatuses.map { it.copy(lastState = ContainerState(terminated = StateTerminated(exitCode = 1, finishedAt = ended))) }))
      }
    val oldLoop = crashing("old-loop", "2026-11-01T08:00:00Z", 2000, "2026-12-04T14:04:00Z")
    val release = crashing("release", "2026-12-04T14:00:00Z", 3, "2026-12-04T14:05:00Z")
    // Made weeks ago, crashing for the last ten minutes.
    val lately = crashing("lately", "2026-11-01T08:00:00Z", 6, "2026-12-04T14:05:30Z")
    val noImage = pod("no-image", rs = null, hash = null, waiting = "ImagePullBackOff", created = "2026-12-04T13:00:00Z")
    val items = Attention.items(listOf(oldLoop, noImage, lately, release), emptyList(), now).map { (it as AttentionItem.FailingWorkload).workload.name }
    assertEquals(listOf("release", "lately", "no-image", "old-loop"), items)
  }

  @Test
  fun whenAPodStartedToFailIsNotBeforeItWasMade() {
    fun failing(restarts: Int, ended: String?) =
      KubePod(PodMeta(creationTimestamp = "2026-12-04T13:00:00Z"), status = PodStatus(containerStatuses = listOf(ContainerStatus(restartCount = restarts, lastState = ContainerState(terminated = ended?.let { StateTerminated(finishedAt = it) })))))
    assertEquals(Instant.parse("2026-12-04T13:00:00Z"), failing(0, null).failingSince)
    assertEquals(Instant.parse("2026-12-04T13:00:00Z"), failing(2000, "2026-12-04T14:00:00Z").failingSince)
    // 10 s, 20 s and 40 s; then 310 s and two more of 5 min.
    assertEquals(Instant.parse("2026-12-04T13:58:50Z"), failing(3, "2026-12-04T14:00:00Z").failingSince)
    assertEquals(Instant.parse("2026-12-04T13:44:50Z"), failing(7, "2026-12-04T14:00:00Z").failingSince)
    assertEquals(null, KubePod().failingSince)
  }

  @Test
  fun ignoresPodsPendingForLessThanTheGrace() {
    val fresh = pod("p", rs = null, hash = null, unschedulable = true, created = "2026-12-04T14:05:30Z")
    val old = pod("q", rs = null, hash = null, unschedulable = true, created = "2026-12-04T13:00:00Z")
    val items = Attention.items(listOf(fresh, old), emptyList(), now)
    assertEquals(listOf(WorkloadRef("Pod", "media", "q")), items.map { (it as AttentionItem.Unschedulable).workload })
  }

  @Test
  fun aPodItsSchedulerWroteNothingOnIsToldPastTheGrace() {
    fun unseen(name: String, created: String = "2026-12-04T13:00:00Z", spec: PodSpec = PodSpec(schedulerName = "volcano")) =
      pod(name, rs = null, hash = null, created = created).let { it.copy(spec = spec, status = PodStatus(phase = "Pending")) }
    val gated = PodCondition("PodScheduled", "False", "SchedulingGated")
    val pods =
      listOf(
        unseen("a"),
        unseen("fresh", created = "2026-12-04T14:05:30Z"),
        unseen("placed", spec = PodSpec(nodeName = "wasabi", schedulerName = "volcano")),
        unseen("planned").let { it.copy(status = it.status.copy(nominatedNodeName = "wasabi")) },
        unseen("held", spec = PodSpec(schedulingGates = listOf(NamedRef("queue")), schedulerName = "volcano")).let { it.copy(status = it.status.copy(conditions = listOf(gated))) },
        unseen("let-in", spec = PodSpec(schedulerName = "default-scheduler")).let { it.copy(status = it.status.copy(conditions = listOf(gated))) },
      )
    val items = Attention.items(pods, emptyList(), now).filterIsInstance<AttentionItem.Unschedulable>()
    assertEquals(listOf("a" to "volcano", "let-in" to "default-scheduler"), items.map { it.workload.name to it.unseen })
    val failed = unseen("a").let { it.copy(status = it.status.copy(conditions = listOf(PodCondition("PodScheduled", "False", "SchedulerError", "running Bind plugin: refused")))) }
    val item = Attention.items(listOf(failed), emptyList(), now).single() as AttentionItem.Unschedulable
    assertEquals("a scheduler that failed on it did look", "running Bind plugin: refused" to null, item.message to item.unseen)
  }

  @Test
  fun failuresComeBeforeNodesAndScheduling() {
    val node = KubeNode(NodeMeta("wasabi"), status = NodeStatus(conditions = listOf(NodeCondition("Ready", "Unknown"))))
    val items =
      Attention.items(listOf(pod("q", rs = null, hash = null, unschedulable = true), pod("a", waiting = "ImagePullBackOff")), listOf(node), now)
    assertTrue(items[0] is AttentionItem.FailingWorkload)
    assertTrue(items[1] is AttentionItem.NodeNotReady)
    assertTrue(items[2] is AttentionItem.Unschedulable)
  }

  @Test
  fun aFinishedErrorCountsAsFailing() {
    val p =
      pod("j", rs = null, hash = null).let {
        it.copy(status = it.status.copy(containerStatuses = listOf(ContainerStatus("main", state = ContainerState(terminated = StateTerminated("Error", 1))))))
      }
    assertEquals("Error", p.problem)
  }

  private fun json(s: String) = kotlinx.serialization.json.Json.parseToJsonElement(s) as kotlinx.serialization.json.JsonObject

  @Test
  fun certificatesThatNeedAPersonFailingFirst() {
    fun cert(name: String, ready: String, notAfter: String, renewal: String) =
      json("""{"metadata":{"namespace":"media","name":"$name","creationTimestamp":"2026-01-01T00:00:00Z"},"status":{"notAfter":"$notAfter","renewalTime":"$renewal","conditions":[{"type":"Ready","status":"$ready","message":"issuer not found"}]}}""")
    val items =
      CertManagerModule.problems(
        CertManagerLists(
          listOf(
            cert("fine", "True", "2027-02-01T00:00:00Z", "2027-01-01T00:00:00Z"),
            cert("expiring", "True", "2026-12-07T14:06:00Z", "2026-11-07T00:00:00Z"),
            cert("broken", "False", "2027-02-01T00:00:00Z", "2027-01-01T00:00:00Z"),
          )
        ),
        now,
      )
    assertEquals(
      listOf(CertManagerModule.item("media", "broken", raw("issuer not found"), failing = true), CertManagerModule.item("media", "expiring", raw("Expires in 3 d, not renewed"), failing = false)),
      items.map { it.en() },
    )
    assertEquals(listOf(Severity.FAIL, Severity.WARN), items.map { it.severity })
  }

  @Test
  fun databasesWithoutAPrimaryOrShortOfInstances() {
    fun pg(name: String, status: String) = json("""{"metadata":{"namespace":"media","name":"$name","creationTimestamp":"2026-01-01T00:00:00Z"},"spec":{"instances":3},"status":$status}""")
    val items =
      CloudNativePgModule.problems(
        Databases(listOf(
          pg("ok", """{"readyInstances":3,"currentPrimary":"ok-1","targetPrimary":"ok-1"}"""),
          pg("short", """{"readyInstances":2,"currentPrimary":"short-1","targetPrimary":"short-1"}"""),
          pg("headless", """{"readyInstances":0}"""),
        )),
        now,
      )
    assertEquals(listOf(CloudNativePgModule.item("media", "headless", raw("No primary"), failing = true), CloudNativePgModule.item("media", "short", raw("2 of 3 instances ready"), failing = false)), items.map { it.en() })
  }

  private fun jobPod(job: String, finished: String?, exitCode: Int = 1, namespace: String = "media") =
    KubePod(
      metadata = PodMeta(name = "$job-x", namespace = namespace, ownerReferences = listOf(OwnerReference(kind = "Job", name = job, controller = true)), creationTimestamp = "2026-12-04T13:00:00Z"),
      status = PodStatus(phase = "Failed", containerStatuses = listOf(ContainerStatus(name = "main", state = ContainerState(terminated = StateTerminated(reason = if (exitCode == 0) "Completed" else "Error", exitCode = exitCode, finishedAt = finished))))),
    )

  @Test
  fun failedRunsOfACronJobAreOneItem() {
    val cronJobs = mapOf(("media" to "backup-1") to "backup", ("media" to "backup-2") to "backup", ("media" to "backup-3") to "backup", ("batch" to "backup-1") to "backup")
    val items =
      Attention.items(
        listOf(
          jobPod("backup-1", "2026-12-04T13:01:00Z"),
          jobPod("backup-2", "2026-12-04T14:01:00Z"),
          jobPod("backup-2", "2026-12-04T13:31:00Z"),
          jobPod("backup-3", "2026-12-04T14:05:00Z", exitCode = 0),
          jobPod("backup-1", "2026-12-04T12:00:00Z", namespace = "batch"),
          jobPod("migrate", "2026-12-04T12:00:00Z"),
        ),
        emptyList(),
        now,
        cronJobs,
      )
    assertEquals(
      listOf(
        AttentionItem.FailingCronJob("batch", "backup", 1, "Error", "2026-12-04T12:00:00Z"),
        AttentionItem.FailingCronJob("media", "backup", 2, "Error", "2026-12-04T14:01:00Z"),
      ),
      items.filterIsInstance<AttentionItem.FailingCronJob>(),
    )
    assertEquals(listOf(WorkloadRef("Job", "media", "migrate")), items.filterIsInstance<AttentionItem.FailingWorkload>().map { it.workload })
  }

  @Test
  fun aFailedRunShowsAsItsJobWhileItsCronJobIsUnknown() {
    val items = Attention.items(listOf(jobPod("backup-1", null)), emptyList(), now)
    assertEquals(listOf(WorkloadRef("Job", "media", "backup-1")), items.map { (it as AttentionItem.FailingWorkload).workload })
  }

  @Test
  fun aCrashLoopReadWholeWhileItsContainerRunsKeepsItsLine() {
    val line = pod("a", waiting = "CrashLoopBackOff", restarts = 5)
    val running = pod("a", restarts = 5).let { it.copy(spec = PodSpec(containers = listOf(ContainerSpec(name = "main")))) }
    val waiting = line.copy(spec = running.spec)
    val pending = pod("q", rs = null, hash = null, unschedulable = true)
    val scheduled = pod("q", rs = null, hash = null)
    fun key(p: KubePod) = p.metadata.name to p.metadata.namespace
    assertEquals(listOf(line), Attention.withDetails(listOf(line), mapOf(key(running) to running)))
    assertEquals(listOf(waiting), Attention.withDetails(listOf(line), mapOf(key(waiting) to waiting)))
    // What is not a failure follows the whole pod, which was read last.
    assertEquals(listOf(scheduled), Attention.withDetails(listOf(pending), mapOf(key(scheduled) to scheduled)))
    assertEquals(listOf(line, pending), Attention.withDetails(listOf(line, pending), emptyMap()))
  }

  private fun node(name: String, ready: Boolean = true, pressures: List<String> = emptyList(), cordonedAt: String? = null, taintAt: String? = null, cordoned: Boolean = cordonedAt != null || taintAt != null) =
    KubeNode(
      NodeMeta(name, writes = NodeWrites(unschedulable = cordonedAt.orEmpty())),
      NodeSpec(unschedulable = cordoned, taints = if (cordoned) listOf(NodeTaint(KubeNode.UNSCHEDULABLE_TAINT, "NoSchedule", taintAt)) else emptyList()),
      NodeStatus(
        conditions =
          listOf(NodeCondition("Ready", if (ready) "True" else "Unknown")) +
            listOf("MemoryPressure", "DiskPressure", "PIDPressure").map { NodeCondition(it, if (it in pressures) "True" else "False") }
      ),
    )

  @Test
  fun aNodeUnderPressureIsOneItemWithEveryPressure() {
    val items = Attention.items(emptyList(), listOf(node("fine"), node("full", pressures = listOf("PIDPressure", "DiskPressure")), node("tight", pressures = listOf("MemoryPressure"))), now)
    assertEquals(listOf(AttentionItem.NodePressure("full", listOf("DiskPressure", "PIDPressure")), AttentionItem.NodePressure("tight", listOf("MemoryPressure"))), items)
    assertEquals(listOf(Severity.WARN, Severity.WARN), items.map { it.severity })
  }

  @Test
  fun whatANodeReportsAgainstItselfIsTold() {
    fun reports(name: String, vararg conditions: Pair<String, String>, ago: Duration = Duration.ofMinutes(20), ready: Boolean = true, pressures: List<String> = emptyList()) =
      node(name, ready = ready, pressures = pressures).let { n ->
        n.copy(status = n.status.copy(conditions = n.status.conditions + conditions.map { (type, status) -> NodeCondition(type, status, (now - ago).toString(), message = "$type of $name") }))
      }
    fun told(vararg nodes: KubeNode) = Attention.items(emptyList(), nodes.toList(), now)
    // The node problem detector names a problem, the agent of a cloud and k3s name what works.
    assertEquals(
      listOf(AttentionItem.NodePressure("a", emptyList(), problems = listOf("KernelDeadlock", "ReadonlyFilesystem"), said = "KernelDeadlock of a")),
      told(reports("a", "KernelDeadlock" to "True", "ReadonlyFilesystem" to "True", "NTPProblem" to "False")),
    )
    assertEquals(listOf("EtcdIsVoter=False", "StorageReady=False"), (told(reports("b", "StorageReady" to "False", "EtcdIsVoter" to "False", "KernelReady" to "True")).single() as AttentionItem.NodePressure).problems)
    // A detector that stopped says nothing, nor does what the cloud or a person has under way.
    assertEquals(emptyList<AttentionItem>(), told(reports("c", "KernelDeadlock" to "Unknown", "StorageReady" to "Unknown", "VMEventScheduled" to "True", "MaintenanceInProgress" to "True", "Drained" to "True")))
    assertEquals("one named after what works", emptyList<AttentionItem>(), told(reports("i", "GPUHealthy" to "True", "NetworkAvailable" to "True")))
    assertEquals(listOf("ContainerRuntimeUnhealthy", "GPUHealthy=False"), (told(reports("j", "GPUHealthy" to "False", "ContainerRuntimeUnhealthy" to "True")).single() as AttentionItem.NodePressure).problems.sorted())
    assertEquals("one that may be over soon", emptyList<AttentionItem>(), told(reports("d", "KernelDeadlock" to "True", ago = Duration.ofMinutes(2))))
    assertEquals("one item with its pressures", listOf(AttentionItem.NodePressure("e", listOf("DiskPressure"), problems = listOf("KernelDeadlock"), said = "KernelDeadlock of e")), told(reports("e", "KernelDeadlock" to "True", pressures = listOf("DiskPressure"))))
    assertEquals("one that is down has an item already", listOf(AttentionItem.NodeNotReady::class), told(reports("f", "KernelDeadlock" to "True", ready = false)).map { it::class })
    val leaving = reports("g", "KernelDeadlock" to "True").let { it.copy(spec = NodeSpec(taints = listOf(NodeTaint("karpenter.sh/disrupted", "NoSchedule")))) }
    assertEquals("one its autoscaler takes away", emptyList<AttentionItem>(), told(leaving))
  }

  @Test
  fun aNodeThatJustJoinedIsNoItemWhileItsNetworkStarts() {
    fun joined(ago: Duration) =
      (now - ago).toString().let { made -> KubeNode(NodeMeta("new", creationTimestamp = made), status = NodeStatus(conditions = listOf(NodeCondition("Ready", "False", made)))) }
    assertEquals(emptyList<AttentionItem>(), Attention.items(emptyList(), listOf(joined(Duration.ofMinutes(2))), now))
    val late = joined(Duration.ofMinutes(6))
    assertEquals(listOf(AttentionItem.NodeNotReady(late)), Attention.items(emptyList(), listOf(late), now))
  }

  @Test
  fun theNodesOfAZoneThatIsDownNameIt() {
    fun placed(name: String, zone: String?, ready: Boolean) =
      KubeNode(NodeMeta(name, labels = listOfNotNull(zone?.let { Fleet.ZONE to it }).toMap()), status = NodeStatus(conditions = listOf(NodeCondition("Ready", if (ready) "True" else "Unknown"))))
    fun zones(vararg nodes: KubeNode) = Attention.items(emptyList(), nodes.toList(), now).associate { (it as AttentionItem.NodeNotReady).node.metadata.name to it.zone }
    val (b1, b2) = placed("b1", "b", false) to placed("b2", "b", false)
    assertEquals(mapOf("b1" to "b", "b2" to "b"), zones(placed("a1", "a", true), b1, b2))
    assertEquals("one of them is ready", mapOf("b1" to null), zones(placed("a1", "a", true), b1, placed("b2", "b", true)))
    val answers = placed("b2", "b", false).copy(status = NodeStatus(conditions = listOf(NodeCondition("Ready", "False"))))
    assertEquals("the kubelet of one of them answers", mapOf("b1" to null, "b2" to null), zones(placed("a1", "a", true), b1, answers))
    assertEquals("a zone of one node", mapOf("b1" to null), zones(placed("a1", "a", true), b1))
    assertEquals("no zone is up", mapOf("b1" to null, "b2" to null), zones(b1, b2))
    assertEquals("nodes without a zone", mapOf("x" to null, "y" to null), zones(placed("a1", "a", true), placed("x", null, false), placed("y", null, false)))
  }

  @Test
  fun aNodeUnderPressureCountsThePodsThatWaitForIt() {
    fun waits(name: String, taint: String) =
      pod(name, unschedulable = true).let { p -> p.copy(status = p.status.copy(conditions = listOf(PodCondition("PodScheduled", "False", "Unschedulable", "0/1 nodes are available: 1 node(s) had untolerated taint {$taint: }.")))) }
    val pods = listOf(waits("a", "node.kubernetes.io/disk-pressure"), waits("b", "node.kubernetes.io/disk-pressure"), waits("c", "pool"))
    val items = Attention.items(pods, listOf(node("full", pressures = listOf("DiskPressure"))), now)
    assertEquals(AttentionItem.NodePressure("full", listOf("DiskPressure"), waiting = 2), items.filterIsInstance<AttentionItem.NodePressure>().single())
  }

  @Test
  fun thePodsNotReadWholeWaitForWhatTheFirstReadOfTheirWorkloadDoes() {
    fun waits(name: String, app: String, message: String?) =
      pod(name, rs = "$app-7f9c", unschedulable = true).let { it.copy(status = it.status.copy(conditions = listOf(PodCondition("PodScheduled", "False", "Unschedulable", message)))) }
    val disk = "0/1 nodes are available: 1 node(s) had untolerated taint {node.kubernetes.io/disk-pressure: }."
    val pool = "0/1 nodes are available: 1 node(s) had untolerated taint {pool: }."
    val web = List(50) { waits("web-$it", "web", disk.takeIf { _ -> it < 20 }) }
    val jobs = List(5) { waits("jobs-$it", "jobs", pool.takeIf { _ -> it == 0 }) }
    val items = Attention.items(web + jobs, listOf(node("full", pressures = listOf("DiskPressure"))), now)
    assertEquals(50, items.filterIsInstance<AttentionItem.NodePressure>().single().waiting)
  }

  @Test
  fun aReadyNodeThatAStartupTaintKeepsClosedIsListed() {
    val key = "node.cilium.io/agent-not-ready"
    fun closed(name: String, written: String = "2026-12-04T10:00:00Z", ready: String = "2026-12-04T09:00:00Z", taint: String = key, effect: String = "NoSchedule") =
      node(name).let { it.copy(metadata = it.metadata.copy(writes = NodeWrites(taints = written)), spec = NodeSpec(taints = listOf(NodeTaint("pool", "NoSchedule"), NodeTaint(taint, effect))), status = NodeStatus(conditions = listOf(NodeCondition("Ready", "True", ready)))) }
    val nodes =
      listOf(
        closed("long"),
        closed("back", ready = "2026-12-04T14:05:00Z"),
        closed("again", written = "2026-12-04T14:05:00Z"),
        closed("undated", written = ""),
        closed("prefers", effect = "PreferNoSchedule"),
        closed("mine", taint = "gpu"),
        closed("cloud", taint = "node.cloudprovider.kubernetes.io/uninitialized", ready = "2026-12-04T11:00:00Z"),
        closed("cordoned").let { it.copy(spec = it.spec.copy(unschedulable = true)) },
      )
    assertEquals(
      listOf(AttentionItem.NodeClosed("cloud", "node.cloudprovider.kubernetes.io/uninitialized", "2026-12-04T11:00:00Z"), AttentionItem.NodeClosed("long", key, "2026-12-04T10:00:00Z")),
      Attention.items(emptyList(), nodes, now),
    )
  }

  @Test
  fun aNodeIsListedAsCordonedOnlyAfterAnHour() {
    val nodes =
      listOf(
        node("just", cordonedAt = "2026-12-04T13:30:00Z"),
        node("long", cordonedAt = "2026-12-04T10:00:00Z"),
        node("taint", taintAt = "2026-12-04T12:00:00Z", cordonedAt = "2026-12-04T14:00:00Z"),
        node("open", cordonedAt = "2026-12-04T10:00:00Z", cordoned = false),
        node("untold", cordoned = true),
      )
    assertEquals(
      listOf(AttentionItem.NodeCordoned("long", "2026-12-04T10:00:00Z"), AttentionItem.NodeCordoned("taint", "2026-12-04T12:00:00Z")),
      Attention.items(emptyList(), nodes, now),
    )
  }

  @Test
  fun aCordonedNodeListedForSomethingWorseIsNotListedTwice() {
    val nodes = listOf(node("down", ready = false, cordonedAt = "2026-12-04T10:00:00Z"), node("full", pressures = listOf("DiskPressure"), cordonedAt = "2026-12-04T10:00:00Z"))
    val items = Attention.items(emptyList(), nodes, now)
    assertEquals(listOf("Node||down|not-ready", "Node||full|pressure"), items.map { it.id.key })
  }

  @Test
  fun podsStillThereTenMinutesAfterTheirGraceAreStuck() {
    fun leaving(name: String, at: String?, rs: String? = "immich-ml-7f9c") = pod(name, rs = rs, hash = rs?.let { "7f9c" }).let { it.copy(metadata = it.metadata.copy(deletionTimestamp = at)) }
    val items =
      Attention.items(
        listOf(
          leaving("stopping", "2026-12-04T14:00:00Z"),
          leaving("stuck-b", "2026-12-04T13:50:00Z"),
          leaving("stuck-a", "2026-12-04T13:20:00Z"),
          leaving("bare", "2026-12-04T13:00:00Z", rs = null),
          leaving("running", null),
        ),
        emptyList(),
        now,
      )
    assertEquals(
      listOf(
        AttentionItem.StuckDeletion(WorkloadRef("Pod", "media", "bare"), listOf("bare"), "2026-12-04T13:00:00Z"),
        AttentionItem.StuckDeletion(WorkloadRef("Deployment", "media", "immich-ml"), listOf("stuck-a", "stuck-b"), "2026-12-04T13:20:00Z"),
      ),
      items,
    )
    assertEquals("Deployment|media|immich-ml|stuck-deletion", items[1].id.key)
  }

  @Test
  fun aTerminatingLineOfThePodTableCarriesItsDeletionTime() {
    val table =
      """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"}],"rows":[{"cells":["held","1/1","Terminating",0],"object":{"metadata":{"name":"held","namespace":"media","deletionTimestamp":"2026-12-04T13:00:00Z"}}}]}"""
    val items = Attention.items(PodTable.parse(table).map { it.asPod() }, emptyList(), now)
    assertEquals(listOf(AttentionItem.StuckDeletion(WorkloadRef("Pod", "media", "held"), listOf("held"), "2026-12-04T13:00:00Z")), items)
  }

  @Test
  fun podsThatDoNotStartOnTheirNodeAreListedPastTheGraceWithTheirLastWarning() {
    val table =
      """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[""" +
        """{"cells":["db-0","0/1","ContainerCreating",0,"<none>","wasabi"],"object":{"metadata":{"name":"db-0","namespace":"media","creationTimestamp":"2026-12-04T13:00:00Z","ownerReferences":[{"kind":"StatefulSet","name":"db","controller":true}]}}},""" +
        """{"cells":["db-1","0/1","Init:0/2",0,"<none>","wasabi"],"object":{"metadata":{"name":"db-1","namespace":"media","creationTimestamp":"2026-12-04T13:30:00Z","ownerReferences":[{"kind":"StatefulSet","name":"db","controller":true}]}}},""" +
        """{"cells":["fresh","0/1","ContainerCreating",0,"<none>","wasabi"],"object":{"metadata":{"name":"fresh","namespace":"media","creationTimestamp":"2026-12-04T14:00:00Z"}}},""" +
        """{"cells":["waiting","0/1","Pending",0,"<none>","<none>"],"object":{"metadata":{"name":"waiting","namespace":"media","creationTimestamp":"2026-12-04T13:00:00Z"}}}""" +
        """]}"""
    val warnings = mapOf(("media" to "db-1") to "FailedAttachVolume: volume is attached to another node")
    // The pod with no node is the scheduler's trouble, listed as unschedulable.
    val items = Attention.items(PodTable.parse(table).map { it.asPod() }, emptyList(), now, warnings = warnings).filterIsInstance<AttentionItem.StuckStarting>()
    assertEquals(
      listOf(AttentionItem.StuckStarting(WorkloadRef("StatefulSet", "media", "db"), "ContainerCreating", listOf("db-0", "db-1"), "2026-12-04T13:00:00Z", "FailedAttachVolume: volume is attached to another node")),
      items,
    )
    assertEquals("StatefulSet|media|db|stuck-starting", items.single().id.key)
  }

  /** A line of the pod table: [status] on [node], of the StatefulSet [set], asked to go at [deleted]. */
  private fun line(name: String, set: String, status: String, node: String, deleted: String? = null) =
    """{"cells":["$name","${if (deleted == null) "0/1" else "1/1"}","$status",0,"<none>","$node"],"object":{"metadata":{"name":"$name","namespace":"media","creationTimestamp":"2026-12-04T10:00:00Z",${deleted?.let { """"deletionTimestamp":"$it",""" }.orEmpty()}"ownerReferences":[{"kind":"StatefulSet","name":"$set","controller":true}]}}}"""

  @Test
  fun whatMachinesDownHoldIsToldOnThem() {
    val deleted = "2026-12-04T13:00:00Z"
    val lines =
      listOf(
        line("db-0", "db", "Terminating", "dead", deleted),
        line("db-1", "db", "Terminating", "gone", deleted),
        // One of its pods is on a machine that answers: the machines are not the whole reason.
        line("queue-0", "queue", "Terminating", "dead", deleted),
        line("queue-1", "queue", "Terminating", "fine", deleted),
        line("agent-0", "agent", "ContainerCreating", "dead"),
        line("cache-0", "cache", "ContainerCreating", "fine"),
      )
    val table = """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[${lines.joinToString(",")}]}"""
    val items = Attention.items(PodTable.parse(table).map { it.asPod() }, listOf(node("fine"), node("dead", ready = false), node("gone", ready = false)), now)
    val db = HeldPods(WorkloadRef("StatefulSet", "media", "db"), listOf("db-0", "db-1"), blocked = true)
    val agent = HeldPods(WorkloadRef("StatefulSet", "media", "agent"), listOf("agent-0"))
    val machines = items.filterIsInstance<AttentionItem.NodeNotReady>()
    assertEquals(mapOf("dead" to listOf(agent, db), "gone" to listOf(db)), machines.associate { it.node.metadata.name to it.held })
    assertEquals(listOf("cache", "queue"), items.filterIsInstance<AttentionItem.OfPods>().map { it.workload.name })
    // An alert about one of these pods goes with the machine too.
    val alert = AttentionItem.Alert("KubePodNotReady", listOf(AlertInstance("f1", target = Subject("Pod", "media", "db-0"))))
    val folded = Attention.foldAlerts(items + alert)
    assertEquals(items, folded.items)
    assertEquals(mapOf(machines.first().id.key to listOf("KubePodNotReady")), folded.alerts)
  }

  @Test
  fun aPodNotReadyOnAMachineDownIsToldOnIt() {
    fun web(name: String, node: String) = unready(name, "2026-12-04T12:00:00Z").copy(spec = PodSpec(nodeName = node))
    val nodes = listOf(node("fine"), node("dead", ready = false))
    val items = Attention.items(listOf(web("web-a", "dead")), nodes, now)
    assertEquals(listOf(listOf("web-a")), (items.single() as AttentionItem.NodeNotReady).held.map { it.pods })
    // One elsewhere is not ready either: the machine is not the whole reason.
    val both = Attention.items(listOf(web("web-a", "dead"), web("web-b", "fine")), nodes, now)
    assertEquals(listOf("web-a", "web-b"), both.filterIsInstance<AttentionItem.NotReadyWorkload>().single().pods.sorted())
    assertEquals(emptyList<HeldPods>(), both.filterIsInstance<AttentionItem.NodeNotReady>().single().held)
  }

  @Test
  fun aKubeletThatStillAnswersKeepsOnlyPodsFromStarting() {
    val table =
      """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[${line("db-0", "db", "Terminating", "sick", "2026-12-04T13:00:00Z")},${line("cache-0", "cache", "ContainerCreating", "sick")}]}"""
    val sick = node("sick").let { it.copy(status = it.status.copy(conditions = listOf(NodeCondition("Ready", "False")))) }
    val web = unready("web-a", "2026-12-04T12:00:00Z").copy(spec = PodSpec(nodeName = "sick"))
    val items = Attention.items(PodTable.parse(table).map { it.asPod() } + web, listOf(node("fine"), sick), now)
    assertEquals(listOf("cache"), items.filterIsInstance<AttentionItem.NodeNotReady>().single().held.map { it.workload.name })
    assertEquals(mapOf("web" to listOf("sick"), "db" to listOf("sick")), items.filterIsInstance<AttentionItem.OfPods>().associate { it.workload.name to it.lost })
  }

  @Test
  fun aGroupWhosePodsAreAllOnOneMachineNamesIt() {
    fun machine(nodes: List<KubeNode>, vararg on: String): String? {
      val lines = on.mapIndexed { i, node -> line("app$i-0", "app$i", "ContainerCreating", node) }
      val table = """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[${lines.joinToString(",")}]}"""
      return (AttentionGroups.entries(Attention.items(PodTable.parse(table).map { it.asPod() }, nodes, now)).single() as AttentionEntry.Group).machine
    }
    val two = listOf(node("n1"), node("n2"))
    assertEquals("n1", machine(two, "n1", "n1", "n1"))
    assertEquals("one is elsewhere", null, machine(two, "n1", "n1", "n2"))
    assertEquals("pods have nowhere else to go", null, machine(listOf(node("n1"), node("n2", cordoned = true)), "n1", "n1", "n1"))
  }

  @Test
  fun aMachineBeingTakenAwayIsNotAlsoSaidToBeNotReady() {
    val table =
      """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[${line("db-0", "db", "Terminating", "dead", "2026-12-04T13:00:00Z")}]}"""
    val leaving = node("dead", ready = false).let { it.copy(spec = NodeSpec(taints = listOf(NodeTaint("karpenter.sh/disrupted", "NoSchedule")))) }
    val item = Attention.items(PodTable.parse(table).map { it.asPod() }, listOf(leaving), now).filterIsInstance<AttentionItem.StuckDeletion>().single()
    assertEquals(NodeRemoval("dead", "Karpenter"), item.removal)
    assertEquals(emptyList<String>(), item.lost)
  }

  @Test
  fun aPodThatFailsToStartIsListedAsFailingNotAsStarting() {
    val table =
      """{"columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[""" +
        """{"cells":["pull","0/1","ImagePullBackOff",0,"<none>","wasabi"],"object":{"metadata":{"name":"pull","namespace":"media","creationTimestamp":"2026-12-04T13:00:00Z"}}}""" +
        """]}"""
    val items = Attention.items(PodTable.parse(table).map { it.asPod() }, emptyList(), now)
    assertTrue(items.single() is AttentionItem.FailingWorkload)
  }

  private fun unready(name: String, since: String?, rs: String? = "web-5d9f", hash: String? = "5d9f", deleting: String? = null) =
    KubePod(
      metadata =
        PodMeta(
          name = name,
          namespace = "media",
          labels = listOfNotNull(hash?.let { "pod-template-hash" to it }).toMap(),
          ownerReferences = listOfNotNull(rs?.let { OwnerReference(kind = "ReplicaSet", name = it, controller = true) }),
          deletionTimestamp = deleting,
        ),
      status =
        PodStatus(
          phase = "Running",
          conditions = listOfNotNull(since?.let { PodCondition("Ready", "False", "ContainersNotReady", lastTransitionTime = it) }),
          containerStatuses = listOf(ContainerStatus(name = "app", ready = false, state = ContainerState(running = StateRunning()))),
        ),
    )

  @Test
  fun runningPodsNotReadyPastTheGraceAreListedByWorkload() {
    val warnings = mapOf(("media" to "web-b") to "Unhealthy: Readiness probe failed: HTTP probe failed with statuscode: 503")
    val items =
      Attention.items(
        listOf(
          unready("web-a", "2026-12-04T13:00:00Z"),
          unready("web-b", "2026-12-04T12:00:00Z"),
          unready("blip", "2026-12-04T14:00:00Z", rs = null, hash = null),
          unready("leaving", "2026-12-04T12:00:00Z", rs = null, hash = null, deleting = "2026-12-04T14:05:00Z"),
          unready("line", null, rs = null, hash = null),
        ),
        emptyList(),
        now,
        warnings = warnings,
      )
    assertEquals(
      listOf(AttentionItem.NotReadyWorkload(WorkloadRef("Deployment", "media", "web"), listOf("web-b", "web-a"), "2026-12-04T12:00:00Z", "Unhealthy: Readiness probe failed: HTTP probe failed with statuscode: 503")),
      items,
    )
    assertEquals("Deployment|media|web|pods-not-ready", items.single().id.key)
  }

  @Test
  fun podsAReadinessGateKeepsOutAreListedWithWhatItSays() {
    val target = "target-health.example.com/web"
    val whole =
      unready("web-a", "2026-12-04T13:00:00Z").let { pod ->
        val conditions = pod.status.conditions + PodCondition(target, "False", "Target.ResponseCodeMismatch", "Health checks failed with these codes: [503]")
        pod.copy(
          metadata = pod.metadata.copy(uid = "a"),
          spec = PodSpec(readinessGates = listOf(ReadinessGate(target))),
          status = pod.status.copy(conditions = conditions, containerStatuses = listOf(ContainerStatus(name = "app", ready = true, state = ContainerState(running = StateRunning())))),
        )
      }
    fun gate(pod: KubePod) = (Attention.items(listOf(pod), emptyList(), now).singleOrNull() as? AttentionItem.NotReadyWorkload)?.gate
    assertEquals(ClosedGate(target, "Health checks failed with these codes: [503]"), gate(whole))
    val probed = unready("web-b", "2026-12-04T12:00:00Z")
    val both = Attention.items(listOf(whole, probed), emptyList(), now, warnings = mapOf(("media" to "web-b") to "Unhealthy: Readiness probe failed")).single() as AttentionItem.NotReadyWorkload
    assertEquals("the pod out for the longest is told", "Unhealthy: Readiness probe failed" to null, both.warning to both.gate)
    assertEquals("nothing said of it yet", ClosedGate(target), gate(whole.copy(status = whole.status.copy(conditions = whole.status.conditions.take(1)))))
    val line = PodSummary("media", "web-a", "wasabi", "Running", 1, 1, 0, meta = whole.metadata, gateClosed = true)
    assertEquals("its line alone does not say since when", null, gate(line.asPod()))
    assertEquals("the next line keeps what was read", gate(whole), gate(Attention.withTimesOf(listOf(line.asPod()), listOf(whole), now).single()))
    assertEquals("let in since", null, gate(Attention.withTimesOf(listOf(line.copy(gateClosed = false).asPod()), listOf(whole), now).single()))
  }

  @Test
  fun aPodAskedToGoIsNotFailingThoughItsContainerWasKilled() {
    val killed =
      KubePod(
        metadata = PodMeta(name = "held", namespace = "media", deletionTimestamp = "2026-12-04T14:05:00Z"),
        status = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus(name = "app", state = ContainerState(terminated = StateTerminated(reason = "Error", exitCode = 137))))),
      )
    assertEquals(null, killed.problem)
    assertTrue(Attention.items(listOf(killed), emptyList(), now).none { it is AttentionItem.FailingWorkload })
  }

  @Test
  fun aMachineDownTellsItsTalosServicesOnItsNodeCard() {
    val node = KubeNode(metadata = NodeMeta(name = "wasabi"))
    val folded =
      TalosItems.fold(
        listOf(
          AttentionItem.NodeNotReady(node),
          TalosItem.Services("wasabi", "10.0.0.5", listOf("etcd", "kubelet"), "etcd: Failed to run"),
          TalosItem.Services("jupiter", "10.0.0.6", listOf("kubelet")),
        )
      )
    assertEquals(
      listOf(AttentionItem.NodeNotReady(node, listOf("etcd", "kubelet"), talosWhy = "etcd: Failed to run"), TalosItem.Services("jupiter", "10.0.0.6", listOf("kubelet"))),
      folded,
    )
  }

  @Test
  fun aMachineRebootedFromHereIsToldOnceAndNeedsNobody() {
    val node = { name: String, ip: String -> KubeNode(metadata = NodeMeta(name = name), status = NodeStatus(addresses = listOf(NodeAddress("InternalIP", ip)))) }
    val other = AttentionItem.NodeNotReady(node("worker-2", "10.0.0.6"))
    val cordoned = AttentionItem.NodeCordoned("worker-1", "2026-12-24T09:00:00Z")
    val items =
      listOf(
        AttentionItem.NodeNotReady(node("worker-1", "10.0.0.5"), listOf("kubelet")),
        other,
        TalosItem.Stage("worker-1", "10.0.0.5", "booting", "2026-12-24T10:00:00Z"),
        TalosItem.Time("worker-1", "10.0.0.5", null),
        cordoned,
      )
    val sent = Instant.parse("2026-12-24T10:00:00Z")
    val told = TalosItems.rebooting(items, mapOf("10.0.0.5" to sent.toEpochMilli()))
    assertEquals(listOf(TalosItem.Rebooting("worker-1", "10.0.0.5", sent.toString()), other, cordoned), told)
    assertEquals(Severity.UNDER_WAY, told.first().severity)
    // A service that has not started yet, on a machine whose Node still says Ready.
    val service = TalosItem.Services("worker-1", "10.0.0.5", listOf("kubelet"))
    assertEquals(listOf(TalosItem.Rebooting("worker-1", "10.0.0.5", sent.toString())), TalosItems.rebooting(listOf(service), mapOf("10.0.0.5" to sent.toEpochMilli())))
    // Its follow over, what is wrong with it is told again.
    assertEquals(items, TalosItems.rebooting(items, emptyMap()))
  }
}
