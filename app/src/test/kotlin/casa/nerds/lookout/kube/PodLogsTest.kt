package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodLogsTest {

  private fun pod(
    name: String = "web-1",
    init: List<ContainerSpec> = emptyList(),
    containers: List<String> = listOf("app"),
    debug: List<String> = emptyList(),
    initStatuses: List<ContainerStatus> = emptyList(),
    statuses: List<ContainerStatus> = emptyList(),
    created: String? = null,
  ) =
    KubePod(
      PodMeta(name = name, namespace = "media", creationTimestamp = created),
      PodSpec(containers = containers.map { ContainerSpec(it) }, initContainers = init, ephemeralContainers = debug.map { EphemeralContainerSpec(it) }),
      PodStatus(phase = "Running", initContainerStatuses = initStatuses, containerStatuses = statuses),
    )

  private val running = ContainerState(running = StateRunning())
  private val crashLoop = ContainerState(waiting = StateWaiting("CrashLoopBackOff"))
  private val crashed = ContainerState(terminated = StateTerminated("Error", 1))
  private val done = ContainerState(terminated = StateTerminated("Completed", 0))
  private val initializing = ContainerState(waiting = StateWaiting("PodInitializing"))

  private val sidecarPod =
    pod(
      init = listOf(ContainerSpec("migrate"), ContainerSpec("proxy", restartPolicy = "Always")),
      containers = listOf("app", "metrics"),
      debug = listOf("debugger-x1"),
    )

  @Test
  fun listsEveryContainerMarkedByWhatItIsToThePod() {
    assertEquals(
      listOf(
        LogContainer("app", ContainerRole.REGULAR),
        LogContainer("metrics", ContainerRole.REGULAR),
        LogContainer("proxy", ContainerRole.SIDECAR),
        LogContainer("migrate", ContainerRole.INIT),
        LogContainer("debugger-x1", ContainerRole.DEBUG),
      ),
      PodLogs.containers(listOf(sidecarPod)),
    )
  }

  @Test
  fun aDebugContainerOfAnotherPodOfTheWorkloadIsListedOnce() {
    val other = pod(name = "web-2", debug = listOf("debugger-y2"))
    val listed = PodLogs.containers(listOf(pod(debug = listOf("debugger-x1")), other, pod(name = "web-3", debug = listOf("debugger-x1"))))
    assertEquals(listOf("app", "debugger-x1", "debugger-y2"), listed.map { it.name })
  }

  @Test
  fun opensOnTheInitContainerThatCrashLoops() {
    val p =
      pod(
        init = listOf(ContainerSpec("migrate")),
        initStatuses = listOf(ContainerStatus("migrate", restartCount = 4, state = crashLoop, lastState = crashed)),
        statuses = listOf(ContainerStatus("app", state = initializing)),
      )
    assertEquals(LogTarget("migrate", previous = true), PodLogs.target(p, preferPrevious = false))
  }

  @Test
  fun opensOnTheInitContainerThatEndedInErrorOnItsOnlyRun() {
    val p =
      pod(
        init = listOf(ContainerSpec("migrate")),
        initStatuses = listOf(ContainerStatus("migrate", state = crashed)),
        statuses = listOf(ContainerStatus("app", state = initializing)),
      )
    // No run before this one: its own log tells why it ended.
    assertEquals(LogTarget("migrate", previous = false), PodLogs.target(p, preferPrevious = true))
  }

  @Test
  fun opensOnTheInitContainerThatStillRuns() {
    val p =
      pod(
        init = listOf(ContainerSpec("check"), ContainerSpec("wait-for-db")),
        initStatuses = listOf(ContainerStatus("check", state = done), ContainerStatus("wait-for-db", state = running)),
        statuses = listOf(ContainerStatus("app", state = initializing)),
      )
    assertEquals("wait-for-db", PodLogs.target(p, preferPrevious = false).container)
  }

  @Test
  fun aRunningSidecarIsNotAPodThatInitializes() {
    val p =
      pod(
        init = listOf(ContainerSpec("proxy", restartPolicy = "Always")),
        containers = listOf("app", "metrics"),
        initStatuses = listOf(ContainerStatus("proxy", state = running)),
        statuses = listOf(ContainerStatus("app", state = running), ContainerStatus("metrics", state = running)),
      )
    // Nothing stands out: the log view opens on every container.
    assertEquals(LogTarget(null, previous = false), PodLogs.target(p, preferPrevious = true))
    assertEquals(LogOpening(all = true, container = null), PodLogs.opening(listOf(p), asked = null))
  }

  @Test
  fun opensOnTheFailingContainerThenTheOneThatRestartedMost() {
    val failing =
      pod(
        containers = listOf("app", "metrics"),
        statuses = listOf(ContainerStatus("app", restartCount = 9, state = running, lastState = crashed), ContainerStatus("metrics", restartCount = 2, state = crashLoop, lastState = crashed)),
      )
    assertEquals(LogTarget("metrics", previous = true), PodLogs.target(failing, preferPrevious = false))
    val restarted =
      pod(containers = listOf("app", "metrics"), statuses = listOf(ContainerStatus("app", state = running), ContainerStatus("metrics", restartCount = 2, state = running, lastState = crashed)))
    // Running again: every container, unless the caller asks for the run that ended.
    assertEquals(LogTarget(null, previous = false), PodLogs.target(restarted, preferPrevious = false))
    assertEquals(LogTarget("metrics", previous = true), PodLogs.target(restarted, preferPrevious = true))
  }

  @Test
  fun aQuietPodLeavesTheChoiceToTheLogView() {
    assertEquals(LogTarget(null, previous = false), PodLogs.target(sidecarPod, preferPrevious = true))
    // A pod read as a table line knows no container name: the log view picks.
    assertEquals(LogTarget(null, previous = false), PodLogs.target(KubePod(), preferPrevious = true))
    val line = KubePod(status = PodStatus(containerStatuses = listOf(ContainerStatus(restartCount = 5, state = crashLoop))))
    assertEquals(LogTarget(null, previous = false), PodLogs.target(line, preferPrevious = true))
  }

  @Test
  fun aContainerRowOpensItsOwnRun() {
    val p =
      pod(
        init = listOf(ContainerSpec("migrate")),
        initStatuses = listOf(ContainerStatus("migrate", restartCount = 1, state = crashLoop, lastState = crashed)),
        statuses = listOf(ContainerStatus("app", state = initializing)),
      )
    assertEquals(LogTarget("migrate", previous = true), PodLogs.target(p, "migrate"))
    assertEquals(LogTarget("app", previous = false), PodLogs.target(p, "app"))
  }

  @Test
  fun initContainersThatRestartedHaveAPreviousRun() {
    val p =
      pod(
        init = listOf(ContainerSpec("migrate"), ContainerSpec("proxy", restartPolicy = "Always")),
        initStatuses = listOf(ContainerStatus("migrate", restartCount = 1, state = crashLoop), ContainerStatus("proxy", state = running, lastState = crashed)),
        statuses = listOf(ContainerStatus("app", state = running)),
      )
    assertEquals(setOf("migrate", "proxy"), PodLogs.restarted(listOf(p)))
  }

  @Test
  fun aContainerStoppedByItsPodsDeletionIsNoFailure() {
    val going =
      pod(containers = listOf("app", "metrics"), statuses = listOf(ContainerStatus("app", state = crashed), ContainerStatus("metrics", restartCount = 2, state = running, lastState = crashed)))
        .let { it.copy(metadata = it.metadata.copy(deletionTimestamp = "2026-12-07T10:00:30Z", deletionGracePeriodSeconds = 30)) }
    assertNull(PodLogs.focus(listOf(going)))
    assertEquals("metrics", PodLogs.target(going, preferPrevious = true).container)
    val healthy = (1..3).map { i -> pod(name = "web-$i", created = "2026-12-07T10:0$i:00Z", statuses = listOf(ContainerStatus("app", ready = true, state = running))) }
    // Asked to go, its container ended in error: it waits its turn with the restarted ones, not ahead of them.
    val restarted = pod(name = "web-restarted", created = "2026-12-01T00:00:00Z", statuses = listOf(ContainerStatus("app", restartCount = 1, ready = true, state = running)))
    assertEquals(listOf("web-restarted", "web-going"), PodLogs.followed(healthy + restarted + going.copy(metadata = going.metadata.copy(name = "web-going", creationTimestamp = "2026-11-30T00:00:00Z")), max = 2).map { it.metadata.name })
  }

  @Test
  fun aContainerHasALogOnceItRan() {
    assertFalse(PodLogs.hasLog(null))
    assertFalse(PodLogs.hasLog(ContainerStatus("app", state = initializing)))
    assertTrue(PodLogs.hasLog(ContainerStatus("app", state = running)))
    assertTrue(PodLogs.hasLog(ContainerStatus("migrate", state = done)))
    assertTrue(PodLogs.hasLog(ContainerStatus("app", restartCount = 2, state = crashLoop)))
  }

  @Test
  fun followsTroubledPodsFirstThenTheNewest() {
    val pods =
      (1..30).map { i -> pod(name = "web-$i", created = "2026-12-07T10:%02d:00Z".format(i), statuses = listOf(ContainerStatus("app", ready = true, state = running))) } +
        pod(name = "web-old-failing", created = "2026-12-01T00:00:00Z", statuses = listOf(ContainerStatus("app", restartCount = 3, state = crashLoop))) +
        pod(name = "web-old-pending", created = "2026-12-01T00:00:01Z", statuses = listOf(ContainerStatus("app", state = initializing)))
    val followed = PodLogs.followed(pods, max = 5)
    assertEquals(listOf("web-old-failing", "web-old-pending", "web-30", "web-29", "web-28"), followed.map { it.metadata.name })
    assertEquals(pods.size, PodLogs.followed(pods, max = 100).size)
  }

  @Test
  fun previousIsOnlyForARunThatEnded() {
    assertFalse(PodLogs.target(pod(statuses = listOf(ContainerStatus("app", state = running))), "app").previous)
    assertTrue(PodLogs.target(pod(statuses = listOf(ContainerStatus("app", restartCount = 1, state = crashLoop))), "app").previous)
  }

  @Test
  fun aPodOfSeveralContainersOpensOnAllOfThemUnlessOneNeedsALook() {
    val quiet = pod(containers = listOf("app", "worker"), statuses = listOf(ContainerStatus("app", state = running), ContainerStatus("worker", state = running)))
    assertEquals(LogOpening(all = true, container = null), PodLogs.opening(listOf(quiet), asked = null))
    // A container asked for (a container row's Logs) opens alone.
    assertEquals(LogOpening(all = false, container = "worker"), PodLogs.opening(listOf(quiet), asked = "worker"))
    val failing = pod(containers = listOf("app", "worker"), statuses = listOf(ContainerStatus("app", state = running), ContainerStatus("worker", restartCount = 3, state = crashLoop)))
    assertEquals(LogOpening(all = false, container = "worker"), PodLogs.opening(listOf(failing), asked = null))
    // One container: no choice to make.
    assertEquals(LogOpening(all = false, container = "app"), PodLogs.opening(listOf(pod(statuses = listOf(ContainerStatus("app", state = running)))), asked = null))
  }

  @Test
  fun aPodThatNamesItsDefaultContainerOpensOnIt() {
    // What a mesh's injector does, so its proxy's access log stays out of the way.
    val meshed =
      KubePod(
        PodMeta(name = "web-1", annotations = mapOf(PodLogs.DEFAULT_CONTAINER to "app")),
        PodSpec(containers = listOf(ContainerSpec("istio-proxy"), ContainerSpec("app"))),
        PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus("istio-proxy", state = running), ContainerStatus("app", state = running))),
      )
    assertEquals("app", PodLogs.named(listOf(meshed)))
    assertEquals(LogOpening(all = false, container = "app"), PodLogs.opening(listOf(meshed), asked = null))
    // A name the pod does not have is no choice.
    val wrong = meshed.copy(metadata = meshed.metadata.copy(annotations = mapOf(PodLogs.DEFAULT_CONTAINER to "gone")))
    assertNull(PodLogs.named(listOf(wrong)))
  }

  @Test
  fun allContainersReadsInitContainersOnceTheyRanAndLeavesDebugOnesOut() {
    val p =
      pod(
        init = listOf(ContainerSpec("migrate"), ContainerSpec("seed"), ContainerSpec("proxy", restartPolicy = "Always")),
        containers = listOf("app"),
        debug = listOf("debugger-x1"),
        initStatuses = listOf(ContainerStatus("migrate", state = done), ContainerStatus("seed"), ContainerStatus("proxy", state = running)),
        statuses = listOf(ContainerStatus("app", state = running)),
      )
    assertEquals(listOf("app", "proxy", "migrate"), PodLogs.allRead(listOf(p)))
  }

  @Test
  fun keepsOnlyTheAnnotationsItReads() {
    val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    val pod = json.decodeFromString(KubePod.serializer(), """{"metadata":{"name":"a","annotations":{"kubectl.kubernetes.io/default-container":"app","kubectl.kubernetes.io/last-applied-configuration":"{...}"}}}""")
    assertEquals(mapOf(PodLogs.DEFAULT_CONTAINER to "app"), pod.metadata.annotations)
  }
}
