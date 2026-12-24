package casa.nerds.lookout.ui.shell

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugFlowTest {

  private fun pod(state: String, phase: String = "Running", node: String? = "n1", going: Boolean = false): KubePod =
    KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"web-1"${if (going) ""","deletionTimestamp":"2026-01-01T00:00:00Z"""" else ""}},"spec":{${node?.let { """"nodeName":"$it",""" }.orEmpty()}"containers":[{"name":"app"}]},
        "status":{"phase":"$phase","containerStatuses":[{"name":"app","state":$state}]}}""",
    )

  private val running = """{"running":{}}"""
  private val crashing = """{"waiting":{"reason":"CrashLoopBackOff"}}"""

  @Test
  fun aPodWhoseContainersAllCrashTakesADebugContainer() {
    assertTrue(debuggable(pod(running)))
    assertTrue(debuggable(pod(crashing)))
    // Its image cannot be pulled: the pod is Pending on its node, with its network up.
    assertTrue(debuggable(pod("""{"waiting":{"reason":"ImagePullBackOff"}}""", phase = "Pending")))
  }

  @Test
  fun aPodWithoutANodeOverOrAskedToGoTakesNone() {
    assertFalse(debuggable(pod("""{"waiting":{}}""", phase = "Pending", node = null)))
    assertFalse(debuggable(pod("""{"terminated":{"exitCode":0}}""", phase = "Succeeded")))
    assertFalse(debuggable(pod(crashing, going = true)))
  }
}
