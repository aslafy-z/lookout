package casa.nerds.lookout.data

import casa.nerds.lookout.integrations.AlertSilences
import casa.nerds.lookout.integrations.VeleroDownloads
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.text.MainSources
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every way Lookout changes a cluster or runs something in it goes through a door of the data
 * layer that takes a proof of the device unlock. The behavior of each door is tested next to
 * it (`NodeShellsTest`, `PortForwardsTest`, ...); this test holds that there are no others.
 */
class WriteDoorsTest {

  /** What a public method of a door class is: it takes a [Proof], it runs only in an open shell window, or it sends no change. */
  private enum class Kind {
    PROOF,
    WINDOW,
    NO_CHANGE,
  }

  /** Every public method of the classes that hold a client able to change a cluster, by what keeps it from sending without the unlock. */
  private val doors: Map<Class<*>, Map<String, Kind>> =
    mapOf(
      NodeShells::class.java to mapOf("create" to Kind.PROOF, "awaitRunning" to Kind.NO_CHANGE),
      DebugContainers::class.java to mapOf("add" to Kind.PROOF, "running" to Kind.NO_CHANGE, "awaitRunning" to Kind.NO_CHANGE),
      // The check reads the name of the machine an address leads to.
      TalosWrites::class.java to mapOf("send" to Kind.PROOF, "check" to Kind.NO_CHANGE),
      ClusterForwards::class.java to mapOf("start" to Kind.PROOF),
      AlertSilences::class.java to mapOf("write" to Kind.PROOF, "getAll" to Kind.NO_CHANGE),
      VeleroDownloads::class.java to mapOf("download" to Kind.PROOF, "getFiles" to Kind.NO_CHANGE, "holds" to Kind.NO_CHANGE, "clear" to Kind.NO_CHANGE),
      TalosDebugShells::class.java to mapOf("pull" to Kind.PROOF, "terminal" to Kind.WINDOW),
      ExecSessions::class.java to mapOf("open" to Kind.WINDOW, "terminal" to Kind.WINDOW),
      ExecSession::class.java to mapOf("run" to Kind.WINDOW),
      // Its events connect a session made in an open window; resize and close change nothing in the container.
      TerminalSession::class.java to mapOf("write" to Kind.WINDOW, "getEvents" to Kind.NO_CHANGE, "resize" to Kind.NO_CHANGE, "close" to Kind.NO_CHANGE),
      // The plan is read, the check made of dry runs, a retry only marks a pod for the next run.
      NodeDrain::class.java to mapOf("run" to Kind.PROOF, "plan" to Kind.NO_CHANGE, "check" to Kind.NO_CHANGE, "retry" to Kind.NO_CHANGE, "getState" to Kind.NO_CHANGE),
      // Opening a window takes a confirmed operation: `open` is internal, the rest only reads or closes it.
      ShellWindow::class.java to
        mapOf("covers" to Kind.NO_CHANGE, "getOpen" to Kind.NO_CHANGE, "active" to Kind.NO_CHANGE, "expire" to Kind.NO_CHANGE, "onLeave" to Kind.NO_CHANGE, "onReturn" to Kind.NO_CHANGE, "close" to Kind.NO_CHANGE),
    )

  /** The doors of [ClusterData] itself; its other public methods read. */
  private val clusterDoors = mapOf("write" to Kind.PROOF, "confirmed" to Kind.PROOF, "unlockShell" to Kind.PROOF, "exec" to Kind.WINDOW, "terminal" to Kind.WINDOW)

  private fun Class<*>.publicMethods(): List<Method> = declaredMethods.filter { Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) && !it.isSynthetic && !it.isBridge && '$' !in it.name }

  private fun Method.takesProof() = parameterTypes.any { Proof::class.java.isAssignableFrom(it) }

  @Test
  fun everyPublicMethodOfADoorClassIsKnownAndADoorTakesAProof() {
    for ((type, methods) in doors) {
      val found = type.publicMethods()
      assertEquals("$type: a public method not classified here (does it send without a proof?)", methods.keys, found.map { it.name }.toSet())
      for (m in found) assertEquals("$type.${m.name} takes a proof exactly when it is a door that needs one", methods.getValue(m.name) == Kind.PROOF, m.takesProof())
    }
  }

  @Test
  fun everyRequestClusterDataSendsTakesAProof() {
    val methods = ClusterData::class.java.publicMethods()
    for ((name, kind) in clusterDoors) {
      val m = methods.filter { it.name == name }
      assertTrue("ClusterData.$name is missing", m.isNotEmpty())
      m.forEach { assertEquals("ClusterData.$name", kind == Kind.PROOF, it.takesProof()) }
    }
    // A request built or sent comes back as Sent: no method gives one without taking a proof.
    // A suspend function gives its result to the Continuation it takes last.
    val sending = methods.filter { m -> (listOf(m.genericReturnType) + m.genericParameterTypes).any { it.typeName.contains(Sent::class.java.name) } }
    assertEquals(setOf("write"), sending.map { it.name }.toSet())
    assertTrue(sending.all { it.takesProof() })
  }

  /**
   * The calls that reach a cluster or a machine with a change or a command, as the clients name
   * them, and the only files of the app that may make them: the doors above. A screen that calls
   * one itself (through `call { kube -> ... }`, say) sends without the unlock.
   */
  private val senders: Map<Regex, Set<String>> =
    mapOf(
      Regex("""\.writes\b""") to setOf("data/ClusterData.kt", "integrations/AlertSilences.kt", "integrations/VeleroDownloads.kt"),
      Regex("""\.portForward\b""") to setOf("data/ClusterData.kt", "integrations/VeleroDownloads.kt"),
      // Listing the node shell pods is a read, open to any screen.
      Regex("""\.nodeShell\b(?!\.list\()""") to setOf("data/ClusterData.kt"),
      Regex("""\.exec\b(?!\(|\.mayExec\()""") to setOf("data/ClusterData.kt"),
      Regex("""\b(kube\(\)|kube|client)\.debug\b""") to setOf("data/ClusterData.kt"),
      Regex("""\btalos(\(\))?\.(send|pullImage|debug)\(""") to setOf("data/ClusterData.kt"),
      Regex("""\b(shell\(\)|debug\(\))\.(create|add)\(""") to setOf("data/NodeShells.kt", "data/DebugContainers.kt"),
      Regex("""\bexec\(\)\.(run|tty)\(|\.run\(target\.namespace""") to setOf("data/ExecSession.kt"),
      Regex("""\btunnels\(\)""") to setOf("data/PortForwards.kt"),
    )

  @Test
  fun onlyTheDoorsCallWhatSends() {
    val prefix = "casa/nerds/lookout/"
    // The clients themselves and the demo's canned server are where these calls are defined or answered.
    val app = MainSources.kotlin.filterKeys { !it.startsWith(prefix + "kube/") && !it.startsWith(prefix + "talos/") && !it.startsWith(prefix + "demo/") }
    for ((pattern, allowed) in senders) {
      val callers = app.filterValues { pattern.containsMatchIn(it) }.keys.map { it.removePrefix(prefix) }.toSet()
      assertEquals("callers of $pattern", allowed, callers)
    }
  }

  @Test
  fun theGateLetsNoChangeThroughWithoutAProof() {
    // A dry run aside, every way through the gate takes a proof or the operation it opened.
    val methods = WriteGate::class.java.publicMethods().associateBy { it.name }
    assertEquals(setOf("check", "confirmed", "send", "write"), methods.keys)
    assertTrue(methods.getValue("confirmed").takesProof())
    assertTrue(methods.getValue("write").takesProof())
    assertTrue(methods.getValue("send").parameterTypes.contains(Confirmed::class.java))
  }
}
