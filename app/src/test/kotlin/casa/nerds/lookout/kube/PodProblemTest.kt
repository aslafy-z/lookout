package casa.nerds.lookout.kube

import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.objects.ObjectLists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodProblemTest {

  private val running = ContainerState(running = StateRunning())
  private val looping = ContainerState(waiting = StateWaiting("CrashLoopBackOff"))
  private val starting = ContainerState(waiting = StateWaiting("PodInitializing"))
  private val completed = ContainerState(terminated = StateTerminated("Completed", 0))
  private val killed = ContainerState(terminated = StateTerminated("Error", 143))

  private fun pod(phase: String, app: ContainerStatus, init: List<ContainerStatus>, initialized: Boolean = true, name: String = "web-7f9-a", workload: String = "web") =
    KubePod(
      PodMeta(name, "shop", labels = mapOf("pod-template-hash" to "7f9"), ownerReferences = listOf(OwnerReference("ReplicaSet", "$workload-7f9", controller = true))),
      PodSpec(nodeName = "worker-1", containers = listOf(ContainerSpec("web")), initContainers = listOf(ContainerSpec("migrate"), ContainerSpec("proxy", restartPolicy = "Always"))),
      PodStatus(phase = phase, conditions = listOf(PodCondition("Initialized", if (initialized) "True" else "False")), containerStatuses = listOf(app), initContainerStatuses = init),
    )

  @Test
  fun anInitContainerThatFailsIsThePodsProblem() {
    val p = pod("Pending", ContainerStatus("web", state = starting), listOf(ContainerStatus("migrate", restartCount = 6, state = looping), ContainerStatus("proxy", state = starting)), initialized = false)
    assertEquals("CrashLoopBackOff", p.problem)
    assertEquals(6, p.restarts)
    assertNull(p.starting)
    assertEquals(Health.FAIL, ObjectLists.health(p))
  }

  @Test
  fun aSidecarThatFailsIsThePodsProblemAndItsRestartsCount() {
    val p = pod("Running", ContainerStatus("web", ready = true, restartCount = 1, state = running), listOf(ContainerStatus("migrate", restartCount = 2, state = completed), ContainerStatus("proxy", restartCount = 4, state = looping)))
    assertEquals("CrashLoopBackOff", p.problem)
    // A plain init container that ended well has told its restarts while it ran.
    assertEquals(5, p.restarts)
  }

  @Test
  fun theProblemOfARegularContainerComesFirst() {
    val p = pod("Running", ContainerStatus("web", state = ContainerState(waiting = StateWaiting("ImagePullBackOff"))), listOf(ContainerStatus("proxy", state = looping)))
    assertEquals("ImagePullBackOff", p.problem)
  }

  @Test
  fun aSidecarStoppedOnceTheWorkIsDoneIsNoProblem() {
    for (phase in listOf("Running", "Succeeded")) assertNull(phase, pod(phase, ContainerStatus("web", state = completed), listOf(ContainerStatus("migrate", state = completed), ContainerStatus("proxy", state = killed))).problem)
  }

  @Test
  fun manyFailingPodsLeaveRoomForAWorkloadThatIsNotReady() {
    val failing = (1..30).map { pod("Running", ContainerStatus("web", state = looping), emptyList(), name = "web-7f9-$it") }
    val other = pod("Running", ContainerStatus("web", state = looping), emptyList(), name = "jobs-7f9-1", workload = "jobs")
    val notReady = (1..3).map { pod("Running", ContainerStatus("web", ready = false, state = running), emptyList(), name = "api-7f9-$it", workload = "api") }
    val read = Attention.troubled(failing + other + notReady)
    assertEquals(Attention.DETAILED, read.size)
    assertTrue(read.containsAll(notReady))
    // One pod of each workload before a second of any.
    assertEquals(listOf("web-7f9-1", "jobs-7f9-1", "web-7f9-2"), read.take(3).map { it.metadata.name })
    assertEquals(failing.take(20), Attention.troubled(failing))
  }

  @Test
  fun aPodStillNotReadyKeepsSinceWhenAsItWasReadWhole() {
    fun line(uid: String, ready: Boolean = false) = pod("Running", ContainerStatus("web", ready = ready, state = running), emptyList()).let { it.copy(metadata = it.metadata.copy(uid = uid)) }
    val since = PodCondition("Ready", "False", lastTransitionTime = "2026-12-07T10:00:00Z")
    val whole = line("a").let { it.copy(status = it.status.copy(conditions = it.status.conditions + since)) }
    fun kept(now: KubePod) = Attention.withTimesOf(listOf(now), listOf(whole)).single().notReadySince
    assertEquals(java.time.Instant.parse("2026-12-07T10:00:00Z"), kept(line("a")))
    assertNull("ready again", kept(line("a", ready = true)))
    assertNull("another pod of the name", kept(line("b")))
  }
}
