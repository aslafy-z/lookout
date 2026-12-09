package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.OwnerReference
import casa.nerds.lookout.kube.PodMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogOwnerTest {
  private val deployment = ObjectKey("Deployment", "media", "jellyfin")
  private val podLog = LogsKey("media", "jellyfin-5d9f8c7b6-x2x4q")

  private fun pod(name: String, vararg owners: OwnerReference, labels: Map<String, String> = emptyMap()) = KubePod(PodMeta(name = name, namespace = "media", labels = labels, ownerReferences = owners.toList()))

  private fun stack(vararg keys: NavKey): MutableList<NavKey> = keys.toMutableList()

  @Test
  fun aPodOfAReplicaSetBelongsToItsDeployment() {
    val pod = pod("jellyfin-5d9f8c7b6-x2x4q", OwnerReference("ReplicaSet", "jellyfin-5d9f8c7b6", controller = true), labels = mapOf("pod-template-hash" to "5d9f8c7b6"))
    assertEquals(deployment, logOwner(podLog, pod))
  }

  @Test
  fun aPodBelongsToItsControllerElseToItself() {
    assertEquals(ObjectKey("StatefulSet", "media", "immich"), logOwner(LogsKey("media", "immich-0"), pod("immich-0", OwnerReference("StatefulSet", "immich", controller = true))))
    assertEquals(ObjectKey("DaemonSet", "media", "agent"), logOwner(LogsKey("media", "agent-x7"), pod("agent-x7", OwnerReference("DaemonSet", "agent", controller = true))))
    // A ReplicaSet of no Deployment (no template hash in its name) is the owner itself.
    assertEquals(ObjectKey("ReplicaSet", "media", "web"), logOwner(LogsKey("media", "web-x7"), pod("web-x7", OwnerReference("ReplicaSet", "web"))))
    assertEquals(ObjectKey("Pod", "media", "debug"), logOwner(LogsKey("media", "debug"), pod("debug")))
    // A pod that could not be read: its own page says why.
    assertEquals(ObjectKey("Pod", "media", "debug"), logOwner(LogsKey("media", "debug")))
  }

  @Test
  fun aMergedLogBelongsToItsWorkload() {
    assertEquals(deployment, logOwner(LogsKey("media", "jellyfin", kind = "Deployment")))
    assertEquals(ObjectKey("StatefulSet", "media", "immich"), logOwner(LogsKey("media", "immich", kind = "StatefulSet", history = true)))
  }

  @Test
  fun aTalosLogBelongsToItsMachine() {
    assertEquals(MachineKey("10.0.0.2", "cp-1"), logOwner(TalosLogKey("10.0.0.2", "cp-1", "kubelet")))
    assertEquals(MachineKey(null, "cp-1"), logOwner(TalosLogKey(null, "cp-1", null)))
    assertNull(logOwner(ObjectKey("Pod", "media", "debug")))
  }

  @Test
  fun aLogOpenedFromATabGetsItsOwnerUnderIt() {
    val now = stack(Tabs, podLog)
    now.ownerUnder(podLog, deployment)
    assertEquals(listOf(Tabs, deployment, podLog), now)
    // Back pops the log: its owner shows.
    now.removeAt(now.lastIndex)
    assertEquals(deployment, now.last())
  }

  @Test
  fun aLogOpenedFromAListOverTheTabsGetsItsOwnerUnderIt() {
    val search = stack(Tabs, SearchKey("jelly"), podLog)
    search.ownerUnder(podLog, deployment)
    assertEquals(listOf(Tabs, SearchKey("jelly"), deployment, podLog), search)
  }

  @Test
  fun aLogOpenedFromItsOwnerIsNotDoubled() {
    val fromOwner = stack(Tabs, deployment, podLog)
    fromOwner.ownerUnder(podLog, deployment)
    assertEquals(listOf(Tabs, deployment, podLog), fromOwner)
    // Asked again (the log read again after a restart of the process): still once.
    val placed = stack(Tabs, podLog).apply { repeat(2) { ownerUnder(podLog, deployment) } }
    assertEquals(listOf(Tabs, deployment, podLog), placed)
  }

  @Test
  fun aLogOpenedFromAnotherPageGoesBackToThatPage() {
    // The pod's own page, a ReplicaSet's, a machine's: Back returns where the log was opened.
    val pod = ObjectKey("Pod", "media", podLog.name)
    val fromPod = stack(Tabs, pod, podLog).apply { ownerUnder(podLog, deployment) }
    assertEquals(listOf(Tabs, pod, podLog), fromPod)
    val talos = TalosLogKey("10.0.0.2", "cp-1", "kubelet")
    val fromMachine = stack(Tabs, MachineKey(null, "cp-1"), talos).apply { ownerUnder(talos, MachineKey("10.0.0.2", "cp-1")) }
    assertEquals(listOf(Tabs, MachineKey(null, "cp-1"), talos), fromMachine)
  }

  @Test
  fun aDockedLogKeepsItsOwnerInThePanes() {
    // In a tall window the log docks under the panes, which show its owner beside the list.
    val placed = stack(Tabs, podLog).apply { ownerUnder(podLog, deployment) }
    assertEquals(TwoPanes(0, 1, dock = 2), largePanes(placed, ::paneOf, ::docks, WidePlace.DOCK))
    // Beside a compact list, the log takes the right pane over its owner.
    assertEquals(TwoPanes(0, 2), largePanes(placed, ::paneOf, ::docks, WidePlace.BESIDE))
  }

  @Test
  fun aLogNoLongerOnTheStackIsLeftAlone() {
    val gone = stack(Tabs, deployment)
    gone.ownerUnder(podLog, deployment)
    assertEquals(listOf(Tabs, deployment), gone)
  }
}
