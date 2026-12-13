package casa.nerds.lookout.talos

import com.google.protobuf.Any
import com.google.protobuf.ByteString
import dev.talos.api.common.Common
import dev.talos.api.machine.Machine
import java.time.Instant
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TalosEventsTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun event(id: String, type: String, data: ByteString): Machine.Event =
    Machine.Event.newBuilder().setId(id).setData(Any.newBuilder().setTypeUrl("talos/runtime/machine.$type").setValue(data)).build()

  private fun service(id: String, name: String, action: Machine.ServiceStateEvent.Action, message: String) =
    event(id, "ServiceStateEvent", Machine.ServiceStateEvent.newBuilder().setService(name).setAction(action).setMessage(message).build().toByteString())

  private fun decoded(type: String, data: ByteString) = TalosEvents.decode(event(ID, type, data))!!

  @Test
  fun theTimeOfAnEventIsReadFromItsId() {
    assertEquals(Instant.parse("2026-12-06T19:46:18Z"), TalosEvents.time("dcarn2ifhibg00e13rrg"))
    assertEquals(Instant.parse("2026-12-06T19:46:20Z"), TalosEvents.time("dcarn32fhibg00e13rs0"))
    assertNull(TalosEvents.time(""))
    assertNull(TalosEvents.time("not-an-xid"))
    assertNull(TalosEvents.time("DCARN2IFHIBG00E13RRG"))
  }

  @Test
  fun aServiceEventTellsItsServiceItsStateAndWhetherItFailed() {
    val failed = TalosEvents.decode(service(ID, "etcd", Machine.ServiceStateEvent.Action.FAILED, "Failed to run pre stage: failed to pull image\n"))!!
    assertEquals(TalosEvent(ID, Instant.parse("2026-12-06T19:46:18Z"), "ServiceState", "etcd", "FAILED: Failed to run pre stage: failed to pull image", warning = true), failed)
    val running = TalosEvents.decode(service(ID, "kubelet", Machine.ServiceStateEvent.Action.RUNNING, "Health check successful"))!!
    assertEquals("RUNNING: Health check successful", running.message)
    assertFalse(running.warning)
  }

  @Test
  fun eachTypeOfEventIsDecodedInTheMachinesOwnWords() {
    val sequence = decoded("SequenceEvent", Machine.SequenceEvent.newBuilder().setSequence("boot").setAction(Machine.SequenceEvent.Action.START).build().toByteString())
    assertEquals(Triple("Sequence", "boot", "START"), Triple(sequence.type, sequence.source, sequence.message))
    assertFalse(sequence.warning)
    val broken =
      decoded("SequenceEvent", Machine.SequenceEvent.newBuilder().setSequence("upgrade").setAction(Machine.SequenceEvent.Action.NOOP).setError(Common.Error.newBuilder().setMessage("install failed")).build().toByteString())
    assertEquals("NOOP: install failed", broken.message)
    assertTrue(broken.warning)

    val phase = decoded("PhaseEvent", Machine.PhaseEvent.newBuilder().setPhase("mountSystem").setAction(Machine.PhaseEvent.Action.STOP).build().toByteString())
    assertEquals(Triple("Phase", "mountSystem", "STOP"), Triple(phase.type, phase.source, phase.message))
    val task = decoded("TaskEvent", Machine.TaskEvent.newBuilder().setTask("startAllServices").setAction(Machine.TaskEvent.Action.START).build().toByteString())
    assertEquals(Triple("Task", "startAllServices", "START"), Triple(task.type, task.source, task.message))

    val address = decoded("AddressEvent", Machine.AddressEvent.newBuilder().setHostname("cp1").addAddresses("10.5.0.2").addAddresses("fd00::2").build().toByteString())
    assertEquals(Triple("Address", "cp1", "10.5.0.2, fd00::2"), Triple(address.type, address.source, address.message))
    assertFalse(address.warning)

    val load = decoded("ConfigLoadErrorEvent", Machine.ConfigLoadErrorEvent.newBuilder().setError("unknown key").build().toByteString())
    assertEquals(Triple("ConfigLoadError", "", "unknown key"), Triple(load.type, load.source, load.message))
    assertTrue(load.warning)
    val validation = decoded("ConfigValidationErrorEvent", Machine.ConfigValidationErrorEvent.newBuilder().setError("install disk is required").build().toByteString())
    assertEquals("ConfigValidationError", validation.type)
    assertTrue(validation.warning)

    val restart = decoded("RestartEvent", Machine.RestartEvent.newBuilder().setCmd(2).build().toByteString())
    assertEquals(Triple("Restart", "", "2"), Triple(restart.type, restart.source, restart.message))
  }

  @Test
  fun aMachineStatusEventTellsTheStageAndWarnsWhenARunningMachineIsNotReady() {
    fun status(stage: Machine.MachineStatusEvent.MachineStage, ready: Boolean, vararg unmet: Pair<String, String>) =
      decoded(
        "MachineStatusEvent",
        Machine.MachineStatusEvent.newBuilder()
          .setStage(stage)
          .setStatus(
            Machine.MachineStatusEvent.MachineStatus.newBuilder()
              .setReady(ready)
              .addAllUnmetConditions(unmet.map { (name, reason) -> Machine.MachineStatusEvent.MachineStatus.UnmetCondition.newBuilder().setName(name).setReason(reason).build() })
          )
          .build()
          .toByteString(),
      )
    val booting = status(Machine.MachineStatusEvent.MachineStage.BOOTING, false, "services" to "kubelet not running", "nodeReady" to "")
    assertEquals(Triple("MachineStatus", "BOOTING", "services: kubelet not running; nodeReady"), Triple(booting.type, booting.source, booting.message))
    // A boot is not ready by nature: only a machine that runs and is not ready warns.
    assertFalse(booting.warning)
    assertTrue(status(Machine.MachineStatusEvent.MachineStage.RUNNING, false, "services" to "etcd not healthy").warning)
    assertFalse(status(Machine.MachineStatusEvent.MachineStage.RUNNING, true).warning)
  }

  @Test
  fun anUnknownTypeKeepsItsNameAndNoText() {
    val unknown = decoded("FutureEvent", ByteString.copyFromUtf8("whatever"))
    assertEquals(TalosEvent(ID, Instant.parse("2026-12-06T19:46:18Z"), "Future", "", "", warning = false), unknown)
  }

  @Test
  fun theMessageThatOpensTheStreamIsNoEvent() {
    assertNull(TalosEvents.decode(Machine.Event.newBuilder().setId(ID).build()))
    assertNull(TalosEvents.decode(Machine.Event.getDefaultInstance()))
  }

  @Test
  fun theStreamIsDecodedMessageByMessageAsItComes() = runTest {
    val first = service("dcarn2ifhibg00e13rrg", "etcd", Machine.ServiceStateEvent.Action.FAILED, "no image")
    val second = event("dcarn32fhibg00e13rs0", "AddressEvent", Machine.AddressEvent.newBuilder().setHostname("cp1").addAddresses("10.5.0.2").build().toByteString())
    val hello = Machine.Event.getDefaultInstance()
    server.enqueue(
      MockResponse.Builder()
        // The opening message and two events, their frames cut across chunks as a stream delivers them.
        .chunkedBody(Buffer().write(Grpc.frame(hello.toByteArray())).write(Grpc.frame(first.toByteArray())).write(Grpc.frame(second.toByteArray())), 7)
        .trailers(Headers.headersOf("grpc-status", "0"))
        .build()
    )
    val grpc = Grpc(server.url("").toString().trimEnd('/'), OkHttpClient())
    val request = Machine.EventsRequest.newBuilder().setTailEvents(200).build().toByteArray()
    val events = grpc.follow("machine.MachineService/Events", request, mapOf("node" to "10.5.0.2")).mapNotNull { TalosEvents.decode(Machine.Event.parseFrom(it)) }.toList()
    assertEquals(listOf("ServiceState" to "etcd", "Address" to "cp1"), events.map { it.type to it.source })
    assertEquals(listOf(true, false), events.map { it.warning })
    val sent = server.takeRequest()
    assertEquals("/machine.MachineService/Events", sent.url.encodedPath)
    assertEquals("10.5.0.2", sent.headers["node"])
    assertEquals(200, Machine.EventsRequest.parseFrom(Grpc.unframe(sent.body!!.toByteArray()).single()).tailEvents)
  }

  @Test
  fun rowsAreNewestFirstWithTheMachineAsTheirObject() {
    val events =
      listOf(
        MachineEvent("cp1", "10.5.0.2", TalosEvent("dcarn2ifhibg00e13rrg", Instant.parse("2026-12-06T19:46:18Z"), "ServiceState", "etcd", "FAILED: no image", warning = true)),
        MachineEvent("w1", "10.5.0.3", TalosEvent("dcarn32fhibg00e13rs0", Instant.parse("2026-12-06T19:46:20Z"), "Address", "w1", "10.5.0.3", warning = false)),
      )
    val rows = TalosEvents.rows(events, warningsOnly = false, foldRepeats = false)
    assertEquals(listOf("Address", "ServiceState"), rows.map { it.reason })
    val failed = rows.last()
    assertEquals("etcd FAILED: no image", failed.message)
    assertEquals(listOf(TalosEvents.KIND, "cp1", "10.5.0.2"), listOf(failed.objectKind, failed.objectName, failed.talosNode))
    assertNull(failed.namespace)
    assertTrue(failed.isWarning)
    assertEquals("talos|cp1|dcarn2ifhibg00e13rrg", failed.key)
    assertEquals(listOf("ServiceState"), TalosEvents.rows(events, warningsOnly = true, foldRepeats = false).map { it.reason })
  }

  @Test
  fun aFoldedRowKeepsItsKeyWhenARepeatArrives() {
    fun failure(id: String, second: Long) = MachineEvent("w1", null, TalosEvent(id, Instant.ofEpochSecond(1_796_586_000 + second), "ServiceState", "kubelet", "FAILED", warning = true))
    val alone = TalosEvents.rows(listOf(failure("a", 0)), warningsOnly = true, foldRepeats = true)
    val repeated = TalosEvents.rows(listOf(failure("a", 0), failure("b", 60)), warningsOnly = true, foldRepeats = true)
    assertEquals(alone.single().key, repeated.single().key)
  }

  @Test
  fun repeatsOfOneServiceOnOneMachineFoldIntoTheLast() {
    fun failure(machine: String, id: String, second: Long, text: String) =
      MachineEvent(machine, null, TalosEvent(id, Instant.ofEpochSecond(1_796_586_000 + second), "ServiceState", "kubelet", "FAILED: $text", warning = true))
    val events = listOf(failure("w1", "a", 0, "first"), failure("w1", "b", 60, "second"), failure("w1", "c", 30, "between"), failure("w2", "d", 10, "other"))
    val rows = TalosEvents.rows(events, warningsOnly = true, foldRepeats = true)
    assertEquals(listOf("w1" to 3, "w2" to 1), rows.map { it.objectName to it.occurrences })
    assertEquals("kubelet FAILED: second", rows.first().message)
    assertEquals(Instant.ofEpochSecond(1_796_586_000), rows.first().firstSeen)
    assertEquals(Instant.ofEpochSecond(1_796_586_060), rows.first().lastSeen)
    assertEquals(4, TalosEvents.rows(events, warningsOnly = true, foldRepeats = false).size)
  }

  private companion object {
    const val ID = "dcarn2ifhibg00e13rrg"
  }
}
