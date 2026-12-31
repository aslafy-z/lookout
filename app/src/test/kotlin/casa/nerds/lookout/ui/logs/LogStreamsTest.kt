package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.ContainerSpec
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.EphemeralContainerSpec
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateTerminated
import org.junit.Assert.assertEquals
import org.junit.Test

class LogStreamsTest {

  private val running = ContainerState(running = StateRunning())

  private fun pod(name: String, containers: List<String> = listOf("app", "proxy"), init: List<ContainerSpec> = emptyList(), initStatuses: List<ContainerStatus> = emptyList(), debug: List<String> = emptyList()) =
    KubePod(
      PodMeta(name = name, namespace = "shop"),
      PodSpec(containers = containers.map { ContainerSpec(it) }, initContainers = init, ephemeralContainers = debug.map { EphemeralContainerSpec(it) }),
      PodStatus(phase = "Running", initContainerStatuses = initStatuses, containerStatuses = containers.map { ContainerStatus(it, state = running) }),
    )

  @Test
  fun aStreamIsNamedByItsPodAndContainer() {
    assertEquals("web-1/app", LogStream("web-1", "app").key)
    assertEquals(LogStream("web-1", "app"), LogStream.of("web-1/app"))
    // No container: the kubelet picks the pod's only one.
    assertEquals(LogStream("web-1", null), LogStream.of(LogStream("web-1", null).key))
  }

  @Test
  fun allContainersReadsEveryContainerOfEveryPod() {
    val plan = LogStreams.plan(listOf(pod("web-1"), pod("web-2")), listOf("app", "proxy"), all = true)
    assertEquals(listOf("web-1", "web-2"), plan.pods)
    assertEquals(listOf("web-1/app", "web-1/proxy", "web-2/app", "web-2/proxy"), plan.followed.map { it.key })
    assertEquals(plan.followed, plan.read)
  }

  @Test
  fun oneContainerReadsItInEveryPod() {
    val plan = LogStreams.plan(listOf(pod("web-1"), pod("web-2")), listOf("proxy"), all = false)
    assertEquals(listOf("web-1/proxy", "web-2/proxy"), plan.followed.map { it.key })
  }

  @Test
  fun theCapCountsStreamsNotPods() {
    // 20 pods of 3 containers would be 60 streams: as many pods are followed as fit in the cap.
    val pods = (1..20).map { pod("web-$it", containers = listOf("app", "proxy", "agent")) }
    val plan = LogStreams.plan(pods, listOf("app", "proxy", "agent"), all = true)
    assertEquals(PodLogs.MAX_STREAMS / 3, plan.pods.size)
    assertEquals(PodLogs.MAX_STREAMS, plan.followed.size)
    // One container a pod: the cap on pods holds first.
    assertEquals(PodLogs.MAX_FOLLOWED, LogStreams.plan(pods + (21..30).map { pod("web-$it") }, listOf("app"), all = false).pods.size)
  }

  @Test
  fun theFirstPodIsAlwaysReadItsStreamsCut() {
    val big = pod("web-1", containers = (1..40).map { "c$it" })
    val plan = LogStreams.plan(listOf(big, pod("web-2")), (1..40).map { "c$it" }, all = true)
    assertEquals(listOf("web-1"), plan.pods)
    assertEquals(PodLogs.MAX_STREAMS, plan.followed.size)
    assertEquals(PodLogs.MAX_STREAMS, plan.read.size)
  }

  @Test
  fun anInitContainerIsReadOnceItRanAndFollowedOnlyWhileItCanWriteMore() {
    val p =
      pod(
        "web-1",
        containers = listOf("app"),
        init = listOf(ContainerSpec("migrate"), ContainerSpec("seed"), ContainerSpec("wait"), ContainerSpec("mesh", restartPolicy = "Always")),
        initStatuses =
          listOf(
            ContainerStatus("migrate", state = ContainerState(terminated = StateTerminated("Completed", 0))),
            ContainerStatus("seed", state = ContainerState(terminated = StateTerminated("Error", 1))),
            // Not run yet: nothing to read.
            ContainerStatus("wait"),
            ContainerStatus("mesh", state = running),
          ),
      )
    val plan = LogStreams.plan(listOf(p), listOf("app", "migrate", "seed", "wait", "mesh"), all = true)
    assertEquals(listOf("web-1/app", "web-1/migrate", "web-1/seed", "web-1/mesh"), plan.read.map { it.key })
    // The one that ended well has no more to write; the failed one runs again.
    assertEquals(listOf("web-1/app", "web-1/seed", "web-1/mesh"), plan.followed.map { it.key })
  }

  @Test
  fun aDebugContainerIsReadOnlyInItsOwnPod() {
    val plan = LogStreams.plan(listOf(pod("web-1", debug = listOf("debugger-x1")), pod("web-2")), listOf("app", "debugger-x1"), all = true)
    assertEquals(listOf("web-1/app", "web-1/debugger-x1", "web-2/app"), plan.followed.map { it.key })
  }

  /** [n] pods of a rollout, made at [hour]. */
  private fun release(prefix: String, n: Int, hour: Int, containers: List<String> = listOf("app")) = (1..n).map { i -> pod("$prefix-$i", containers).let { it.copy(metadata = it.metadata.copy(creationTimestamp = "2026-12-23T%02d:00:%02dZ".format(hour, i))) } }

  @Test
  fun theNewPodsOfARolloutTakeTheSlotsOfTheOldOnesAsTheyGo() {
    val old = release("old", 20, 8)
    val new = release("new", 20, 9)
    val names = old.map { it.metadata.name }
    fun joins(found: List<KubePod>, busy: List<String>) = LogStreams.joining(found, busy.toSet(), busy.size, listOf("app"), all = false).pods.map { it.first.metadata.name }
    // Every slot is taken: none joins, and none is forgotten.
    assertEquals(emptyList<String>(), joins(old + new, names))
    // Five old ones went: the newest take their place, whether or not they were seen before.
    assertEquals(listOf("new-20", "new-19", "new-18", "new-17", "new-16"), joins(old.drop(5) + new, names.drop(5)))
    assertEquals(20, joins(new, emptyList()).size)
  }

  @Test
  fun aPodThatJoinsNeedsItsStreamsFreeAndTheContainerRead() {
    val two = release("new", 3, 9, listOf("app", "proxy"))
    val capped = LogStreams.joining(two, setOf("old-1"), streams = 27, containers = listOf("app", "proxy"), all = true)
    assertEquals(listOf("new-3/app", "new-3/proxy"), capped.pods.single().second.map { it.key })
    assertEquals(true, capped.capped)
    // Renamed by the release: its stream would only be refused.
    assertEquals(emptyList<Any>(), LogStreams.joining(release("new", 2, 9, listOf("web")), setOf("old-1"), 1, listOf("app"), all = false).pods)
    // On its way out: it is not followed anew.
    val leaving = two.first().let { it.copy(metadata = it.metadata.copy(deletionTimestamp = "2026-12-23T09:10:00Z")) }
    assertEquals(emptyList<Any>(), LogStreams.joining(listOf(leaving), emptySet(), 0, listOf("app"), all = false).pods)
  }

  @Test
  fun theContainersOfferedAreThoseOfThePodsNow() {
    fun state(vararg containers: String) = LogsUiState(containers = PodLogs.containers(listOf(pod("web-1", containers.toList()))), allContainers = containers.toList(), container = "app")
    fun LogsUiState.now(vararg containers: String) = listOf(pod("web-2", containers.toList())).let { offering(PodLogs.containers(it), PodLogs.allRead(it)) }
    val added = state("app").now("app", "proxy")
    assertEquals(listOf("app", "proxy"), added.containers.map { it.name })
    assertEquals(false, added.readsGone())
    assertEquals(true, state("app").now("web").readsGone())
    // Every container is read: the filter on the one that went is lifted.
    val filtered = state("app", "proxy").copy(all = true, onlyContainer = "proxy")
    assertEquals(null, filtered.now("app", "agent").onlyContainer)
    assertEquals("proxy", filtered.now("proxy", "agent").onlyContainer)
    assertEquals(1, LogsUiState(pods = listOf("web-1", "web-2"), allPods = listOf("web-2", "web-3")).followedPods)
  }

  @Test
  fun aLogReadAgainKeepsItsPodsAndFillsUpFromTheOthers() {
    // web-b was deleted while followed: its stream would only answer 404.
    assertEquals(listOf("web-a", "web-c", "web-d"), LogStreams.readOrder(listOf("web-a", "web-b", "web-c"), setOf("web-b"), listOf("web-a", "web-c", "web-d")))
    // Every pod read is gone: the next ones of the workload are read.
    assertEquals(listOf("web-d"), LogStreams.readOrder(listOf("web-b"), setOf("web-b"), listOf("web-d")))
    // The pods read keep the workload's order (failing first), not the sorted one they are shown in.
    assertEquals(listOf("web-z", "web-a", "web-m"), LogStreams.readOrder(listOf("web-a", "web-z"), emptySet(), listOf("web-z", "web-m", "web-a")))
  }

  @Test
  fun anInitContainerThatStartsAfterTheLogOpenedIsReadOnce() {
    val inits = listOf(ContainerSpec("plugins"), ContainerSpec("own-data"), ContainerSpec("migrate"))
    val done = ContainerState(terminated = StateTerminated(reason = "Completed", exitCode = 0))
    val containers = listOf("app", "plugins", "own-data", "migrate")
    val first = pod("web-1", listOf("app"), inits, listOf(ContainerStatus("plugins", state = running)))
    val known = LogStreams.plan(listOf(first), containers, all = true).read.mapTo(HashSet()) { it.key }
    assertEquals(emptyList<LogStream>(), LogStreams.started(first, containers, known))
    // One that ran between two looks is read too, though it is over; the one not started is not.
    val later = pod("web-1", listOf("app"), inits, listOf(ContainerStatus("plugins", state = done), ContainerStatus("own-data", state = done), ContainerStatus("migrate")))
    assertEquals(listOf("web-1/own-data"), LogStreams.started(later, containers, known).map { it.key })
    assertEquals(emptyList<LogStream>(), LogStreams.started(later, containers, known + "web-1/own-data"))
  }
}
