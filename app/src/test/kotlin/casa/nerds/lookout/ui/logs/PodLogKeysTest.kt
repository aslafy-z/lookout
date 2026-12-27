package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.ContainerSpec
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.CrashedRun
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.OwnerReference
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateWaiting
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.OwnedLog
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class PodLogKeysTest {

  private val web = WorkloadRef("Deployment", "shop", "web")
  private val page = ObjectKey("Deployment", "shop", "web")

  private fun pod(name: String, status: ContainerStatus = ContainerStatus("app", state = ContainerState(running = StateRunning())), phase: String = "Running", owner: OwnerReference? = OwnerReference("ReplicaSet", "web-7d9c", controller = true)) =
    KubePod(
      PodMeta(name = name, namespace = "shop", labels = mapOf("pod-template-hash" to "7d9c"), ownerReferences = listOfNotNull(owner)),
      PodSpec(containers = listOf(ContainerSpec("app"))),
      PodStatus(phase = phase, containerStatuses = listOf(status)),
    )

  private val crashing = ContainerStatus("app", restartCount = 3, state = ContainerState(waiting = StateWaiting("CrashLoopBackOff")))
  private val pulling = ContainerStatus("app", state = ContainerState(waiting = StateWaiting("ImagePullBackOff")))

  @Test
  fun aWorkloadOfOnePodOpensItsOwnLog() {
    assertEquals(OwnedLog(LogsKey("shop", "web", kind = "Deployment"), page), workloadLogs(web, listOf(pod("web-7d9c-a"))))
    assertEquals(OwnedLog(LogsKey("shop", "web", kind = "Deployment"), page), workloadLogs(web, listOf(pod("web-7d9c-a"), pod("web-7d9c-b"))))
  }

  @Test
  fun aFailingPodIsOpenedOnInTheLogOfItsWorkload() {
    val pods = listOf(pod("web-7d9c-a"), pod("web-7d9c-b", crashing))
    assertEquals(OwnedLog(LogsKey("shop", "web", "app", previous = true, kind = "Deployment", pod = "web-7d9c-b"), page), workloadLogs(web, pods))
  }

  @Test
  fun aFailingPodWithNoRunBeforeLeavesTheOthersShown() {
    assertEquals(OwnedLog(LogsKey("shop", "web", "app", kind = "Deployment"), page), workloadLogs(web, listOf(pod("web-7d9c-b", pulling))))
  }

  @Test
  fun thePodsOfWhatRunsNoneOpenTheirOwnLog() {
    val alone = pod("tool", owner = null)
    assertEquals(OwnedLog(LogsKey("shop", "tool"), ObjectKey("Pod", "shop", "tool")), workloadLogs(alone.workload, listOf(alone)))
    val static = pod("etcd-cp-1", owner = OwnerReference("Node", "cp-1", controller = true))
    assertEquals(LogsKey("shop", "etcd-cp-1"), workloadLogs(static.workload, listOf(static)).log)
    assertEquals(OwnedLog(LogsKey("shop", "web-7d9c-a"), page), workloadLogs(WorkloadRef("Service", "shop", "web"), listOf(pod("web-7d9c-a"))))
  }

  @Test
  fun aJobThatEndedOpensItsLog() {
    val job = WorkloadRef("Job", "shop", "import")
    val ended = pod("import-x", phase = "Succeeded", owner = OwnerReference("Job", "import", controller = true))
    assertEquals(LogsKey("shop", "import", kind = "Job"), workloadLogs(job, listOf(ended)).log)
  }

  @Test
  fun aRunThatCrashedIsOpenedAlone() {
    val run = CrashedRun(pod("web-7d9c-b"), "app")
    assertEquals(OwnedLog(LogsKey("shop", "web", "app", previous = true, kind = "Deployment", pod = "web-7d9c-b"), page), crashLogs(run, web))
    assertEquals("on the page of the pod", LogsKey("shop", "web-7d9c-b", "app", previous = true), crashLogs(run, WorkloadRef("Pod", "shop", "web-7d9c-b")).log)
  }

  @Test
  fun aJobWithoutAPodOpensWhatTheStoreKeptOfItsEnd() {
    val end = Instant.parse("2026-12-24T08:00:00Z")
    fun until(now: String) = endedJobLogs("shop", "import", end, Instant.parse(now))
    val kept = LogsKey("shop", "import", kind = "Job", history = true)
    assertEquals(kept.copy(until = end.epochSecond + 60), until("2026-12-24T12:00:00Z"))
    assertEquals("it just ended", kept, until("2026-12-24T08:00:30Z"))
    assertEquals(kept, endedJobLogs("shop", "import", null, end))
  }
}
