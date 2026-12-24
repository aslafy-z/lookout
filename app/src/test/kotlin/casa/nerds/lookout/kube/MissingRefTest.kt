package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The object a pod waits for that the cluster does not have, by the words of the kubelet and the scheduler. */
class MissingRefTest {
  private fun pod(waiting: StateWaiting?, phase: String = "Pending", conditions: List<PodCondition> = emptyList(), node: String? = "n1") =
    KubePod(
      metadata = PodMeta(name = "web-1", namespace = "shop"),
      spec = PodSpec(nodeName = node),
      status = PodStatus(phase = phase, conditions = conditions, containerStatuses = listOf(ContainerStatus(name = "main", state = ContainerState(waiting = waiting)))),
    )

  private fun mount(message: String, at: String) =
    KubeEvent(ObjectMeta(name = "web-1.$at"), ObjectReference(kind = "Pod", name = "web-1", namespace = "shop"), "FailedMount", message, "Warning", lastTimestamp = at)

  private val creating = StateWaiting("ContainerCreating")

  @Test
  fun aContainerThatCannotBeConfiguredNamesIt() {
    assertEquals(Ref("Secret", "shop", "db-app"), MissingRef.of(pod(StateWaiting("CreateContainerConfigError", "secret \"db-app\" not found")), emptyList()))
    assertEquals(Ref("ConfigMap", "shop", "settings"), MissingRef.of(pod(StateWaiting("CreateContainerConfigError", "configmap \"settings\" not found")), emptyList()))
  }

  @Test
  fun theLastMountThatFailsNamesIt() {
    val tls = mount("MountVolume.SetUp failed for volume \"tls\" : secret \"site-tls\" not found", "2026-12-24T10:00:00Z")
    val files = mount("MountVolume.SetUp failed for volume \"files\" : configmap \"files\" not found", "2026-12-24T10:02:00Z")
    assertEquals(Ref("ConfigMap", "shop", "files"), MissingRef.of(pod(creating), listOf(files, tls)))
    assertNull("it runs: the event is of its start", MissingRef.of(pod(null, phase = "Running"), listOf(tls)))
  }

  @Test
  fun aPodWithoutItsClaimWaitsForIt() {
    val waits = PodCondition("PodScheduled", "False", "Unschedulable", "0/3 nodes are available: persistentvolumeclaim \"data\" not found. preemption: 0/3 nodes are available")
    assertEquals(Ref("PersistentVolumeClaim", "shop", "data"), MissingRef.of(pod(null, conditions = listOf(waits), node = null), emptyList()))
  }

  @Test
  fun anObjectThatIsThereIsNotMissing() {
    assertNull(MissingRef.of(pod(StateWaiting("CreateContainerConfigError", "couldn't find key password in Secret shop/db-app")), emptyList()))
    assertNull(MissingRef.of(pod(creating), listOf(mount("MountVolume.SetUp failed for volume \"tls\" : references non-existent secret key: tls.crt", "2026-12-24T10:00:00Z"))))
  }
}
