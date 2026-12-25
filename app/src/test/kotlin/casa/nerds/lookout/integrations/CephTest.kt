package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionGroups
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodCondition
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateWaiting
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.now.whereOf
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CephTest {

  private fun warn(message: String) = CephCheck(message, "HEALTH_WARN")

  /** The checks of a cluster that lost a host, as Rook writes them in the CephCluster status: by code. */
  private val hostDown =
    mapOf(
      "AUTH_INSECURE_CLIENT_KEY_TYPE" to warn("7 auth client entities with insecure key types"),
      "AUTH_INSECURE_KEYS_ALLOWED" to warn("Monitors are configured to allow auth using insecure key types"),
      "BLUESTORE_SLOW_OP_ALERT" to warn("2 OSD(s) experiencing slow operations in BlueStore"),
      "OSD_DOWN" to warn("5 osds down"),
      "OSD_HOST_DOWN" to warn("1 host (5 osds) down"),
      "OSD_ZONE_DOWN" to warn("1 zone (5 osds) down"),
      "PG_AVAILABILITY" to warn("Reduced data availability: 11 pgs inactive"),
      "PG_DEGRADED" to warn("Degraded data redundancy: 3000/6000 objects degraded (50.000%), 700 pgs degraded, 720 pgs undersized"),
      "SLOW_OPS" to warn("1 slow ops, oldest one blocked for 4000 sec, osd.3 has slow ops"),
    )

  @Test
  fun checksComeByWhatTheyThreaten() {
    assertEquals(
      listOf("PG_AVAILABILITY", "OSD_DOWN", "OSD_HOST_DOWN", "OSD_ZONE_DOWN", "PG_DEGRADED", "BLUESTORE_SLOW_OP_ALERT", "SLOW_OPS", "AUTH_INSECURE_CLIENT_KEY_TYPE", "AUTH_INSECURE_KEYS_ALLOWED"),
      Ceph.checks(hostDown).map { it.first },
    )
    assertEquals("Reduced data availability: 11 pgs inactive", Ceph.checks(hostDown).first().second.message)
  }

  @Test
  fun eachClusterInTroubleIsAnItemOfItsOwn() {
    fun cluster(namespace: String, health: String, details: Map<String, CephCheck> = emptyMap()) = CephCluster(ArgoMeta("main", namespace), CephClusterStatus(ceph = CephHealth(health = health, details = details)))
    val down = mapOf("OSD_DOWN" to warn("5 osds down"))
    val one = RookCephModule.problems(listOf(cluster("rook", "HEALTH_WARN", down)), Instant.EPOCH)
    assertEquals(listOf("5 osds down"), one.map { it.message.en() })
    val two = RookCephModule.problems(listOf(cluster("rook", "HEALTH_WARN", down), cluster("rook-2", "HEALTH_ERR"), cluster("rook-3", "HEALTH_OK")), Instant.EPOCH)
    assertEquals(listOf("rook/main: 5 osds down", "rook-2/main"), two.map { it.message.en() })
    assertEquals(listOf(Severity.WARN, Severity.FAIL), two.map { it.severity })
    assertEquals("cards of their own", 3, AttentionGroups.entries(List(3) { one.single() }).size)
    assertEquals(CephKey, two[0].target(null))
    assertNull("its title says what it is", whereOf(two[0]))
    assertEquals(listOf("CephCluster|rook|main|storage", "CephCluster|rook-2|main|storage"), two.map { it.id.key })
  }

  @Test
  fun anErrorComesBeforeEveryWarning() {
    val checks = Ceph.checks(hostDown + ("MON_CLOCK_SKEW" to CephCheck("clock skew detected on mon.b", "HEALTH_ERR")))
    assertEquals("MON_CLOCK_SKEW", checks.first().first)
  }

  @Test
  fun aHealthNobodyChecksAnyMoreIsNotTheHealthOfNow() {
    val now = Instant.parse("2026-12-23T12:00:00Z")
    fun cluster(checked: String?, health: String = "HEALTH_OK", check: CephStatusCheck = CephStatusCheck()) =
      CephCluster(ArgoMeta("main", "rook"), CephClusterStatus(ceph = CephHealth(health, lastChecked = checked)), CephClusterSpec(CephHealthCheck(CephDaemonHealth(check))))
    fun items(c: CephCluster) = RookCephModule.problems(listOf(c), now)
    val old = "2026-12-20T12:00:00Z"
    val item = items(cluster(old)).single()
    assertEquals("Last checked" to old, item.event?.let { it.said.en() to it.at })
    assertEquals("The Rook operator may not run", item.message.en())
    assertEquals("Ceph not checked", item.title?.en())
    assertEquals("Ceph HEALTH_WARN", items(cluster(old, "HEALTH_WARN")).single().title?.en())
    assertEquals(emptyList<Any>(), items(cluster("2026-12-23T11:59:00Z")))
    assertEquals(emptyList<Any>(), items(cluster(null)))
    assertEquals("checks turned off", emptyList<Any>(), items(cluster(old, check = CephStatusCheck(disabled = true))))
    assertEquals("one check every ten minutes", emptyList<Any>(), items(cluster("2026-12-23T11:20:00Z", check = CephStatusCheck(interval = "10m"))))
    assertEquals(1, items(cluster("2026-12-23T11:20:00Z")).size)
    assertEquals("OLD" to "Ceph", tile(listOf(cluster(old)), now))
  }

  @Test
  fun aClusterItsOperatorCannotConfigureIsToldWhateverItsHealth() {
    val now = Instant.parse("2026-12-23T12:00:00Z")
    val error = "failed to configure local ceph cluster: failed the ceph version check"
    fun failed(health: String?, checked: String = "2026-12-23T11:59:00Z", details: Map<String, CephCheck> = emptyMap()) =
      CephCluster(ArgoMeta("main", "rook"), CephClusterStatus("Progressing", error, CephHealth(health, details, lastChecked = checked), state = "Error"))
    fun item(c: CephCluster) = RookCephModule.problems(listOf(c), now).single()
    for (health in listOf("HEALTH_OK", null)) {
      val item = item(failed(health))
      assertEquals("Rook cannot configure Ceph", item.title?.en())
      assertEquals(error, item.message.en())
      assertEquals(Severity.WARN, item.severity)
    }
    val warned = item(failed("HEALTH_WARN", details = mapOf("OSD_DOWN" to warn("5 osds down"))))
    assertEquals("Ceph HEALTH_WARN", warned.title?.en())
    assertEquals("5 osds down\nRook cannot configure it: $error", warned.message.en())
    assertEquals("an error of an operator that stopped is old", "The Rook operator may not run", item(failed("HEALTH_OK", checked = "2026-12-20T12:00:00Z")).message.en())
    val working = CephCluster(ArgoMeta("main", "rook"), CephClusterStatus("Progressing", "Configuring Ceph OSDs", CephHealth("HEALTH_OK"), state = "Creating"))
    assertEquals(emptyList<Any>(), RookCephModule.problems(listOf(working), now))
    assertNull("its page tells the error in words", Ceph.state(failed("HEALTH_OK").status))
    assertNull("a health that Rook 1.17 could not read", Ceph.failure(CephClusterStatus("Ready", "Failed to configure ceph cluster", CephHealth("HEALTH_ERR"), state = "Error")))
    assertEquals(listOf("rook", "a-fine"), Ceph.byTrouble(listOf(cluster("a-fine", "HEALTH_OK"), failed("HEALTH_OK")), now).map { it.metadata.namespace })
  }

  @Test
  fun aCheckLookoutDoesNotKnowComesBeforeSettings() {
    val checks = Ceph.checks(mapOf("POOL_APP_NOT_ENABLED" to warn("1 pool(s) do not have an application enabled"), "RECENT_CRASH" to warn("2 daemons have recently crashed")))
    assertEquals(listOf("RECENT_CRASH", "POOL_APP_NOT_ENABLED"), checks.map { it.first })
  }

  @Test
  fun noCheckGivesNone() {
    assertEquals(emptyList<Pair<String, CephCheck>>(), Ceph.checks(emptyMap()))
  }

  private fun cluster(namespace: String, health: String?, phase: String? = "Ready", message: String? = null) =
    CephCluster(ArgoMeta(namespace, namespace), CephClusterStatus(phase, message, CephHealth(health)))

  @Test
  fun theClusterThatNeedsALookComesFirst() {
    val clusters = listOf(cluster("a-fine", "HEALTH_OK"), cluster("b-warn", "HEALTH_WARN"), cluster("c-silent", null), cluster("d-err", "HEALTH_ERR"), cluster("a-warn", "HEALTH_WARN"))
    assertEquals(listOf("d-err", "a-warn", "b-warn", "c-silent", "a-fine"), Ceph.byTrouble(clusters).map { it.metadata.namespace })
  }

  @Test
  fun aSettledClusterSaysNothingOfItsPhase() {
    assertNull(Ceph.state(cluster("a", "HEALTH_OK").status))
    assertNull(Ceph.state(cluster("a", "HEALTH_OK", "Connected").status))
    assertEquals("Progressing: Configuring Ceph Mons", Ceph.state(cluster("a", "HEALTH_WARN", "Progressing", "Configuring Ceph Mons").status))
    assertEquals("Failure", Ceph.state(cluster("a", null, "Failure", "").status))
  }

  private val running = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("osd", ready = true, state = ContainerState(running = StateRunning()))))

  private fun osdPod(id: Int, node: String? = "n1", status: PodStatus = running, deleting: Boolean = false, suffix: String = "-6d5f7c9b8-abcde", device: String? = "hdd") =
    KubePod(
      PodMeta("rook-ceph-osd-$id$suffix", "rook-ceph", labels = mapOf("app" to "rook-ceph-osd", "ceph-osd-id" to "$id") + listOfNotNull(device?.let { "device-class" to it }), deletionTimestamp = if (deleting) "2026-12-06T10:00:00Z" else null),
      PodSpec(nodeName = node),
      status,
    )

  private fun osdDeployment(id: Int, replicas: Int, host: String) =
    Json.parseToJsonElement(
        """{"metadata":{"name":"rook-ceph-osd-$id","labels":{"app":"rook-ceph-osd","ceph-osd-id":"$id"}},
        "spec":{"replicas":$replicas,"template":{"metadata":{"labels":{"device-class":"ssd","topology-location-host":"$host"}},"spec":{"nodeSelector":{"kubernetes.io/hostname":"$host"}}}}}"""
      )
      .jsonObject

  @Test
  fun anOsdSaysWhyItIsDownAsFarAsItsPodTells() {
    val crashing = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("osd", state = ContainerState(waiting = StateWaiting("CrashLoopBackOff")))))
    val unplaced = PodStatus(phase = "Pending", conditions = listOf(PodCondition("PodScheduled", "False", "Unschedulable", "0/3 nodes are available")))
    val starting = PodStatus(phase = "Pending", containerStatuses = listOf(ContainerStatus("osd", state = ContainerState(waiting = StateWaiting("PodInitializing")))))
    val notReady = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("osd", ready = false, state = ContainerState(running = StateRunning()))))
    val osds =
      Ceph.osds(
        listOf(osdPod(0), osdPod(1, node = "wasabi"), osdPod(2, status = crashing), osdPod(3, node = null, status = unplaced), osdPod(4, status = starting), osdPod(5, deleting = true), osdPod(6, status = notReady)),
        listOf(osdDeployment(7, 0, "n2"), osdDeployment(8, 1, "n3"), osdDeployment(0, 1, "n1")),
        notReady = setOf("wasabi"),
      )
    assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 0), osds.map { it.id })
    assertEquals(
      listOf(
        "Node wasabi is not ready",
        "Its pod fails: CrashLoopBackOff",
        "Its pod is not scheduled: 0/3 nodes are available",
        "Its pod does not run: PodInitializing",
        "Its pod is being deleted",
        "Its pod runs but is not ready",
        "Its Deployment is scaled to 0",
        "Its Deployment has no pod",
        null,
      ),
      osds.map { it.why?.en() },
    )
    assertEquals(listOf(true, true, true, true, true, true, true, true, false), osds.map { it.down })
    val healthy = osds.last()
    assertEquals("osd.0", healthy.name)
    assertEquals("rook-ceph-osd-0-6d5f7c9b8-abcde", healthy.pod)
    assertEquals("rook-ceph-osd-0", healthy.deployment)
    assertEquals("n1" to "hdd", healthy.node to healthy.deviceClass)
    val scaledDown = osds.first { it.id == 7 }
    assertEquals(Triple(null, "rook-ceph-osd-7", "n2"), Triple(scaledDown.pod, scaledDown.deployment, scaledDown.node))
    assertEquals("ssd", scaledDown.deviceClass)
  }

  @Test
  fun anOsdDownWithItsMachineOpensTheMachine() {
    val osds =
      Ceph.osds(
        listOf(osdPod(0), osdPod(1, node = "worker-3"), osdPod(2, node = null, status = PodStatus(phase = "Pending"))),
        listOf(osdDeployment(2, 1, "worker-3"), osdDeployment(4, 1, "worker-3"), osdDeployment(5, 0, "worker-3"), osdDeployment(6, 1, "n1")),
        notReady = setOf("worker-3"),
      )
    val machine = Ref("Node", null, "worker-3")
    val opens = osds.associate { it.id to it.opens("rook-ceph") }
    assertEquals(machine, opens[1])
    assertEquals("its pod waits for the only node it may run on", machine, opens[2])
    assertEquals("its pod went with the node", machine, opens[4])
    assertEquals(List(3) { "Node worker-3 is not ready" }, osds.filter { it.id in setOf(1, 2, 4) }.map { it.why?.en() })
    assertEquals("scaled down by hand", Ref("Deployment", "rook-ceph", "rook-ceph-osd-5"), opens[5])
    assertEquals(Ref("Pod", "rook-ceph", "rook-ceph-osd-0-6d5f7c9b8-abcde"), opens[0])
    assertEquals(Ref("Deployment", "rook-ceph", "rook-ceph-osd-6"), opens[6])
  }

  @Test
  fun theFullestOsdsFollowTheOnesThatAreDown() {
    val states = listOf(0.61, 0.86, 0.40, 0.91, 0.95).withIndex().associate { (id, fill) -> id to OsdState(up = id != 4, isIn = true, fill = fill) }
    val osds = Ceph.osds(List(5) { osdPod(it) }, emptyList(), emptySet(), states)
    assertEquals(listOf(4, 3, 1, 0, 2), osds.map { it.id })
    assertEquals(listOf(false, true, true, false, false), osds.map { it.nearFull })
    assertEquals("an OSD that is down says why, not how full it was", listOf(null, 0.91, 0.86, 0.61, 0.40), osds.map { it.fill })
  }

  @Test
  fun theMetricsTellAnOsdDownOrOutWhereItsPodDoesNot() {
    val osds =
      Ceph.osds(
        listOf(osdPod(0), osdPod(1), osdPod(2), osdPod(3, node = "wasabi")),
        emptyList(),
        notReady = setOf("wasabi"),
        states = mapOf(0 to OsdState(up = true, isIn = true), 1 to OsdState(up = false, isIn = true), 2 to OsdState(up = true, isIn = false), 3 to OsdState(up = false, isIn = false), 9 to OsdState(up = false)),
      )
    assertEquals(listOf(1, 3, 9, 2, 0), osds.map { it.id })
    assertEquals(
      listOf("Ceph counts it down while its pod runs", "Node wasabi is not ready · out: Ceph keeps no data on it", "Ceph counts it down", "out: Ceph keeps no data on it", null),
      osds.map { it.why?.en() },
    )
    assertEquals(listOf(true, true, true, false, false), osds.map { it.down })
    // Known to the metrics alone (a cluster Rook only connects to): nothing to open.
    assertEquals(null to null, osds.first { it.id == 9 }.let { it.pod to it.deployment })
  }

  @Test
  fun aPodNamedLikeAnOsdCountsWithoutItsLabel() {
    val osds = Ceph.osds(listOf(osdPod(4, suffix = "", device = null).let { it.copy(metadata = it.metadata.copy(labels = mapOf("app" to "rook-ceph-osd"))) }), emptyList(), emptySet())
    assertEquals(listOf("osd.4"), osds.map { it.name })
    assertNull(osds.single().why)
  }

  @Test
  fun thePodThatStaysTellsTheStateOfAnOsdBeingReplaced() {
    val osds = Ceph.osds(listOf(osdPod(2, deleting = true, suffix = "-old"), osdPod(2, suffix = "-new")), emptyList(), emptySet())
    assertEquals("rook-ceph-osd-2-new", osds.single().pod)
    assertNull(osds.single().why)
  }

  private fun tile(clusters: List<CephCluster>, now: Instant = Instant.EPOCH) = RookCephModule.tile(clusters, now).let { it.value?.en() to it.label.en() }

  private fun health(health: String, used: Long = 0, total: Long = 0) = CephCluster(status = CephClusterStatus(ceph = CephHealth(health, capacity = CephCapacity(bytesUsed = used, bytesTotal = total))))

  @Test
  fun theTileReadsTheClusterThatNeedsALookFirst() {
    assertEquals("OK" to "Ceph, 43% full", tile(listOf(health("HEALTH_OK", 43, 100))))
    assertEquals("an unknown fill is left out", "WARN" to "Ceph", tile(listOf(health("HEALTH_WARN"))))
    assertEquals("ERR" to "Ceph, 90% full", tile(listOf(health("HEALTH_OK", 10, 100), health("HEALTH_ERR", 90, 100))))
    assertEquals(null to "Ceph", tile(emptyList()))
  }
}
