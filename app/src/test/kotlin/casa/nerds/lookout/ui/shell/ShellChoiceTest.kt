package casa.nerds.lookout.ui.shell

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.txt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellChoiceTest {

  /** A pod of a `server`, a `proxy` and a `metrics`, whose statuses come sorted by name, as the kubelet writes them. */
  private fun pod(annotations: String = "", down: Set<String> = emptySet(), debug: Boolean = false): KubePod {
    fun status(name: String) = """{"name":"$name","state":{${if (name in down) """"waiting":{"reason":"CrashLoopBackOff"}""" else """"running":{}"""}}}"""
    val ephemeral = if (debug) """{"name":"lookout-debug-ab1cd","state":{"running":{}}}""" else ""
    return KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"web-1","annotations":{$annotations}},
        "spec":{"containers":[{"name":"server"},{"name":"proxy"},{"name":"metrics"}],"ephemeralContainers":[${if (debug) """{"name":"lookout-debug-ab1cd"}""" else ""}]},
        "status":{"phase":"Running","containerStatuses":[${listOf("metrics", "proxy", "server").joinToString(",", transform = ::status)}],"ephemeralContainerStatuses":[$ephemeral]}}""",
    )
  }

  private fun names(container: String) = """"kubectl.kubernetes.io/default-container":"$container""""

  @Test
  fun aShellOpensInTheFirstContainerOfTheSpecNotTheFirstByName() {
    assertEquals("server", ShellChoice.container(pod(), null))
  }

  @Test
  fun aShellOpensInTheContainerThePodNamesForIt() {
    assertEquals("proxy", ShellChoice.container(pod(names("proxy")), null))
    // The name of a container the pod does not have says nothing.
    assertEquals("server", ShellChoice.container(pod(names("gone")), null))
  }

  @Test
  fun aContainerThatDoesNotRunIsPassedOverUnlessItIsAskedForOrNoneRuns() {
    assertEquals("proxy", ShellChoice.container(pod(down = setOf("server")), null))
    assertEquals("server", ShellChoice.container(pod(names("proxy"), down = setOf("proxy")), null))
    assertEquals("server", ShellChoice.container(pod(down = setOf("server")), "server"))
    assertEquals("server", ShellChoice.container(pod(down = setOf("server", "proxy", "metrics")), null))
  }

  @Test
  fun aRunningDebugContainerIsTakenWhenAskedFor() {
    assertEquals("lookout-debug-ab1cd", ShellChoice.container(pod(debug = true), "lookout-debug-ab1cd"))
    assertEquals("server", ShellChoice.container(pod(debug = true), null))
  }

  @Test
  fun theSheetSaysWhatEndsATerminal() {
    assertTrue(ShellChoice.hint(terminal = true, available = true).en().contains("10 minutes away from Lookout ends it", ignoreCase = true))
    assertFalse(ShellChoice.hint(terminal = false, available = true).en().contains("minute"))
  }

  @Test
  fun whatAShellRisksIsSaidOfAnyCluster() {
    val risk = txt(R.string.shell_warning).en()
    assertFalse(risk, "Argo" in risk)
    assertTrue(risk, "manifest" in risk && "restart" in risk)
  }
}
