package casa.nerds.lookout.data

import casa.nerds.lookout.text.en
import casa.nerds.lookout.kube.ExecEvent
import casa.nerds.lookout.kube.ExecStatus
import casa.nerds.lookout.kube.Tty
import casa.nerds.lookout.talos.DebugProfile
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosDebugRun
import dev.talos.api.machine.Image
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosDebugShellsTest {

  private var readOnly = false
  private var stored = emptyList<ExecRecord>()
  private var now = 1_000L
  private var pulled = 0
  private var ran = 0
  private var hungUp = false
  private val run = TalosDebugRun("10.5.0.2", "busybox:stable", DebugProfile.PRIVILEGED, listOf("sh"))

  /** A container that prints a secret and exits with 0. */
  private val tty =
    object : Tty {
      override val events: Flow<ExecEvent> = flowOf(ExecEvent.Output(stderr = false, "top-secret".toByteArray()), ExecEvent.Exit(ExecStatus.Success))

      override fun write(bytes: ByteArray) = true

      override fun resize(columns: Int, rows: Int) = Unit

      override suspend fun hangUp() {
        hungUp = true
      }
    }

  private fun shells(pulls: Flow<Image.ImageServicePullResponse> = flowOf(Image.ImageServicePullResponse.newBuilder().setName("docker.io/library/busybox:stable").build())) =
    TalosDebugShells(
      "lab",
      WriteGate { readOnly },
      ExecJournal({ stored }, { stored = it }),
      {
        pulled++
        pulls
      },
      { _, _ ->
        ran++
        tty
      },
      { now },
    )

  @Test
  fun aReadOnlyClusterPullsNothingAndRunsNothing() = runTest {
    readOnly = true
    assertTrue(runCatching { shells().pull(run).toList() }.exceptionOrNull() is ReadOnlyException)
    assertTrue(runCatching { shells().terminal("cp-1", run, "busybox:stable") }.exceptionOrNull() is ReadOnlyException)
    assertEquals(0, pulled)
    assertEquals(0, ran)
    assertTrue(stored.isEmpty())
  }

  @Test
  fun aPullEndsOnTheNameTheMachineStoredTheImageUnder() = runTest {
    val states = shells().pull(run).toList()
    assertNull(states.first().name)
    assertEquals("docker.io/library/busybox:stable", states.last().name)
  }

  @Test
  fun aRefusedPullSaysWhichRoleItTakes() = runTest {
    val error = runCatching { shells(flow { throw GrpcException(7, "not authorized") }).pull(run).toList() }.exceptionOrNull()
    assertTrue(error is IllegalStateException)
    assertTrue(error!!.en().contains("os:admin"))
  }

  @Test
  fun aSessionIsRecordedAsATalosDebugSessionOfItsMachineWithNothingPrinted() = runTest {
    val session = shells().terminal("cp-1", run, "docker.io/library/busybox:stable")
    assertEquals(1, stored.size)
    now = 5_000L
    val events = session.events.toList()
    assertEquals(TerminalEvent.End(0), events.last())

    val record = stored.single()
    assertEquals(TalosDebugNote("docker.io/library/busybox:stable", "PRIVILEGED"), record.talosDebug)
    assertEquals("cp-1", record.node)
    assertEquals("lab", record.cluster)
    assertEquals(listOf("sh"), record.argv)
    assertEquals(ExecRecord.MODE_TERMINAL, record.mode)
    assertEquals(0, record.exit)
    assertEquals(4_000L, record.durationMs)
    assertEquals("", record.namespace + record.pod + record.container)
    assertFalse(Json.encodeToString(ListSerializer(ExecRecord.serializer()), stored).contains("top-secret"))
  }

  @Test
  fun aSessionLeftIsHungUpAndRecordedWithoutAnExitCode() = runTest {
    val session = shells().terminal("cp-1", run, "busybox:stable")
    session.close(ShellWindow.ENDED)
    assertTrue(hungUp)
    assertEquals(ShellWindow.ENDED, stored.single().drop)
    assertNull(stored.single().exit)
  }

  @Test
  fun aClusterTurnedReadOnlyRefusesWhatIsTypedNext() = runTest {
    val session = shells().terminal("cp-1", run, "busybox:stable")
    readOnly = true
    assertTrue(runCatching { session.write("reboot\n".toByteArray()) }.exceptionOrNull() is ReadOnlyException)
  }

  @Test
  fun anOlderRecordWithoutTheMarkStillReads() {
    val old = """[{"id":"1","startedAt":1,"cluster":"lab","namespace":"media","pod":"web-1","container":"app","argv":["sh"],"mode":"terminal"}]"""
    assertNull(Json.decodeFromString(ListSerializer(ExecRecord.serializer()), old).single().talosDebug)
  }

  @Test
  fun theShellOfAMachineIsUnlockedForAPlaceNoPodCanHave() {
    assertEquals(ExecTarget("", "cp-1", "talos-debug"), TalosDebugShells.target("cp-1"))
  }
}
