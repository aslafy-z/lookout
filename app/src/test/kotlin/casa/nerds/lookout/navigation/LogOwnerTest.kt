package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.OwnerReference
import casa.nerds.lookout.kube.PodMeta
import org.junit.Assert.assertEquals
import org.junit.Test

class LogOwnerTest {
  private val deployment = ObjectKey("Deployment", "media", "jellyfin")
  private val podLog = LogsKey("media", "jellyfin-5d9f8c7b6-x2x4q")
  private val fromNow = OwnedLog(podLog, deployment)

  private fun pod(name: String, vararg owners: OwnerReference, labels: Map<String, String> = emptyMap()) = KubePod(PodMeta(name = name, namespace = "media", labels = labels, ownerReferences = owners.toList()))

  private fun stack(vararg keys: NavKey): MutableList<NavKey> = keys.toMutableList()

  /** What LookoutApp's open(tab) does to the stack while a log is docked. */
  private fun MutableList<NavKey>.tabUnderDock() = underDock(docked = true) { while (size > 1) removeAt(lastIndex) }

  @Test
  fun aPodOfAReplicaSetBelongsToItsDeployment() {
    val pod = pod("jellyfin-5d9f8c7b6-x2x4q", OwnerReference("ReplicaSet", "jellyfin-5d9f8c7b6", controller = true), labels = mapOf("pod-template-hash" to "5d9f8c7b6"))
    assertEquals(deployment, logOwner(pod))
  }

  @Test
  fun aPodBelongsToItsControllerElseToItself() {
    assertEquals(ObjectKey("StatefulSet", "media", "immich"), logOwner(pod("immich-0", OwnerReference("StatefulSet", "immich", controller = true))))
    assertEquals(ObjectKey("DaemonSet", "media", "agent"), logOwner(pod("agent-x7", OwnerReference("DaemonSet", "agent", controller = true))))
    // A ReplicaSet of no Deployment (no template hash in its name) is the owner itself.
    assertEquals(ObjectKey("ReplicaSet", "media", "web"), logOwner(pod("web-x7", OwnerReference("ReplicaSet", "web"))))
    assertEquals(ObjectKey("Pod", "media", "debug"), logOwner(pod("debug")))
  }

  @Test
  fun aLogOpenedFromATabOpensOverItsOwner() {
    val now = stack(Tabs).apply { push(fromNow) }
    assertEquals(listOf(Tabs, deployment, podLog), now)
    // Back pops the log: its owner shows.
    now.removeAt(now.lastIndex)
    assertEquals(deployment, now.last())
  }

  @Test
  fun aLogOpenedFromAListOverTheTabsOpensOverItsOwner() {
    val search = stack(Tabs, SearchKey("jelly")).apply { push(fromNow) }
    assertEquals(listOf(Tabs, SearchKey("jelly"), deployment, podLog), search)
  }

  @Test
  fun aLogOpenedFromItsOwnerIsNotDoubled() {
    val fromOwner = stack(Tabs, deployment).apply { push(fromNow) }
    assertEquals(listOf(Tabs, deployment, podLog), fromOwner)
  }

  @Test
  fun aLogOpenedFromAnotherPageGoesBackToThatPage() {
    // The pod's own page, a ReplicaSet's: Back returns where the log was opened.
    val pod = ObjectKey("Pod", "media", podLog.name)
    val fromPod = stack(Tabs, pod).apply { push(fromNow) }
    assertEquals(listOf(Tabs, pod, podLog), fromPod)
  }

  @Test
  fun aDockedLogKeepsItsOwnerInThePanes() {
    // In a tall window the log docks under the panes, which show its owner beside the list.
    val placed = stack(Tabs).apply { openInPanes(Tabs, fromNow, docked = false, atRest = false) }
    assertEquals(listOf(Tabs, deployment, podLog), placed)
    assertEquals(TwoPanes(0, 1, dock = 2), largePanes(placed, ::paneOf, ::docks, WidePlace.DOCK))
    // Beside a compact list, the log takes the right pane over its owner.
    assertEquals(TwoPanes(0, 2), largePanes(placed, ::paneOf, ::docks, WidePlace.BESIDE))
  }

  @Test
  fun anotherLogOfTheListTakesTheDockWithItsOwner() {
    val other = LogsKey("media", "immich-0")
    val immich = ObjectKey("StatefulSet", "media", "immich")
    val s = stack(Tabs, deployment, podLog)
    s.openInPanes(Tabs, OwnedLog(other, immich), docked = true, atRest = false)
    assertEquals(listOf(Tabs, immich, other), s)
  }

  @Test
  fun anOwnerClosedByATabUnderADockedLogIsNotPutBack() {
    val s = stack(Tabs).apply { openInPanes(Tabs, fromNow, docked = false, atRest = false) }
    s.tabUnderDock()
    assertEquals(listOf(Tabs, podLog), s)
    // The owner's arrow closes it under the docked log, for good.
    val closed = stack(Tabs).apply { openInPanes(Tabs, fromNow, docked = false, atRest = false) }
    closed.underDock(docked = true) { closeFrom(deployment) }
    assertEquals(listOf(Tabs, podLog), closed)
  }

  @Test
  fun aListOpenedUnderADockedLogShowsBesideIt() {
    val s = stack(Tabs).apply { openInPanes(Tabs, fromNow, docked = false, atRest = false) }
    s.openInPanes(Tabs, AlertsKey, docked = true, atRest = false)
    assertEquals(listOf(Tabs, AlertsKey, podLog), s)
    assertEquals(TwoPanes(0, 1, dock = 2), largePanes(s, ::paneOf, ::docks, WidePlace.DOCK))
  }

  @Test
  fun aLinkedLogGetsItsWorkloadInPlaceOfItsPod() {
    val pod = ObjectKey("Pod", "media", podLog.name)
    val linked = (listOf(Tabs) + Links.route(LinkTarget.Logs("media", podLog.name)).stack).toMutableList()
    assertEquals(listOf(Tabs, pod, podLog), linked)
    linked.ownerUnder(podLog, deployment)
    assertEquals(listOf(Tabs, deployment, podLog), linked)
    // A bare pod is its own owner: nothing changes.
    val bare = stack(Tabs, pod, podLog).apply { ownerUnder(podLog, pod) }
    assertEquals(listOf(Tabs, pod, podLog), bare)
  }

  @Test
  fun aLateOwnerDoesNotLandBesideAListOpenedSince() {
    val s = stack(Tabs, ObjectKey("Pod", "media", podLog.name), podLog)
    s.openInPanes(Tabs, AlertsKey, docked = true, atRest = false)
    s.ownerUnder(podLog, deployment) // the pod read answers
    assertEquals(listOf(Tabs, AlertsKey, podLog), s)
    assertEquals(TwoPanes(0, 1, dock = 2), largePanes(s, ::paneOf, ::docks, WidePlace.DOCK))
  }

  @Test
  fun aLateOwnerLeavesAStackWithoutTheLogAlone() {
    val back = stack(Tabs, ObjectKey("Pod", "media", podLog.name))
    back.ownerUnder(podLog, deployment)
    assertEquals(listOf(Tabs, ObjectKey("Pod", "media", podLog.name)), back)
    val tab = stack(Tabs, podLog).apply { ownerUnder(podLog, deployment) }
    assertEquals(listOf(Tabs, podLog), tab)
  }

  @Test
  fun aTalosLogOpenedFromItsMachineGetsNoMachineAfterATab() {
    val talos = TalosLogKey("10.0.0.2", "cp-1", null)
    val s = stack(Tabs, MachineKey(null, "cp-1"), talos)
    s.tabUnderDock()
    assertEquals(listOf(Tabs, talos), s)
  }

  @Test
  fun aPageOpenedWithNoOwnerIsPushedAsItIs() {
    val s = stack(Tabs).apply { push(deployment) }
    assertEquals(listOf(Tabs, deployment), s)
    s.openOnTop(fromNow)
    assertEquals(listOf(Tabs, deployment, podLog), s)
    // Opened again over itself: once.
    s.openOnTop(fromNow)
    assertEquals(listOf(Tabs, deployment, podLog), s)
  }
}
