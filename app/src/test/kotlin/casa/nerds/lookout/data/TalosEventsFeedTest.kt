package casa.nerds.lookout.data

import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.grpcFailure
import casa.nerds.lookout.talos.TalosEvent
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TalosEventsFeedTest {

  private val scope = CoroutineScope(Dispatchers.Default)

  @After fun stop() = scope.cancel()

  private fun event(id: String) = TalosEvent(id, null, "ServiceState", "kubelet", "RUNNING", warning = false)

  private suspend fun TalosEventsFeed.await(predicate: (TalosEventsState) -> Boolean) = withTimeout(10_000) { state.first(predicate) }

  @Test
  fun eachMachineIsFollowedAndItsEventsCarryItsName() = runBlocking {
    val feed =
      TalosEventsFeed(
        scope,
        machines = { listOf("cp1" to "10.0.0.1", "w1" to "10.0.0.2") },
        stream = { node, _ ->
          flow {
            emit(event("e-$node"))
            awaitCancellation()
          }
        },
        batch = 10,
      )
    val state = feed.await { it.events?.size == 2 }
    assertEquals(setOf(Triple("cp1", "10.0.0.1", "e-10.0.0.1"), Triple("w1", "10.0.0.2", "e-10.0.0.2")), state.events!!.map { Triple(it.machine, it.node, it.event.id) }.toSet())
    assertEquals(2 to 2, state.machines to state.followed)
    assertEquals(emptyMap<String, ReadFailure>(), state.problems)
  }

  @Test
  fun aBrokenStreamSaysWhyAndResumesAfterItsLastEvent() = runBlocking {
    val asked = CopyOnWriteArrayList<String>()
    val feed =
      TalosEventsFeed(
        scope,
        machines = { listOf("cp1" to "10.0.0.1") },
        stream = { _, after ->
          asked += after ?: "tail"
          flow {
            if (after == null) {
              emit(event("a"))
              emit(event("b"))
              // Long enough for the batch to be handed over before the stream breaks.
              delay(200)
              throw IOException("connection reset")
            }
            emit(event("c"))
            awaitCancellation()
          }
        },
        batch = 10,
      )
    val broken = feed.await { it.problems.isNotEmpty() }
    assertEquals(mapOf("cp1" to raw("connection reset")), broken.problems.mapValues { it.value.said })
    assertEquals(FailureKind.NO_ANSWER, broken.problems.getValue("cp1").kind)
    assertEquals(listOf("a", "b"), broken.events!!.map { it.event.id })
    val resumed = feed.await { it.events?.size == 3 }
    assertEquals(listOf("a", "b", "c"), resumed.events!!.map { it.event.id })
    assertEquals(emptyMap<String, ReadFailure>(), resumed.problems)
    assertEquals(listOf("tail", "b"), asked.toList())
  }

  @Test
  fun anEventAStreamGivesAgainIsHeldOnce() = runBlocking {
    val asked = CopyOnWriteArrayList<String>()
    val feed =
      TalosEventsFeed(
        scope,
        machines = { listOf("cp1" to "10.0.0.1") },
        // It starts again from its tail, whatever it is asked to resume after.
        stream = { _, after ->
          asked += after ?: "tail"
          flow {
            emit(event("a"))
            emit(event("b"))
            if (after == null) {
              delay(200)
              throw IOException("connection reset")
            }
            emit(event("c"))
            awaitCancellation()
          }
        },
        batch = 10,
      )
    val resumed = feed.await { state -> state.events.orEmpty().any { it.event.id == "c" } }
    assertEquals(listOf("a", "b", "c"), resumed.events!!.map { it.event.id })
    assertEquals(listOf("tail", "b"), asked.toList())
  }

  @Test
  fun theEventsOfAMachineThatGoesSilentStayUntilItsTailComes() = runBlocking {
    val asked = CopyOnWriteArrayList<String>()
    val feed =
      TalosEventsFeed(
        scope,
        machines = { listOf("cp1" to "10.0.0.1") },
        stream = { _, after ->
          asked += after ?: "tail"
          flow {
            when (asked.size) {
              1 -> {
                emit(event("a"))
                delay(200)
              }
              2 -> Unit
              else -> {
                emit(event("z"))
                awaitCancellation()
              }
            }
            throw IOException("connection reset")
          }
        },
        batch = 10,
      )
    val seen = CopyOnWriteArrayList<List<String>>()
    withTimeout(20_000) { feed.state.first { s -> s.events?.let { e -> seen += e.map { it.event.id } }; asked.size == 3 && s.problems.isEmpty() } }
    assertEquals(listOf("tail", "a", "tail"), asked.toList())
    assertEquals(listOf(listOf("a"), listOf("z")), seen.filter { it.isNotEmpty() }.distinct())
    assertEquals("never gone in between", seen.indexOfLast { it.isEmpty() }, seen.indexOfFirst { it.isNotEmpty() } - 1)
  }

  @Test
  fun aClusterWithoutTalosMachinesAnswersWithNothing() = runBlocking {
    val feed = TalosEventsFeed(scope, machines = { emptyList() }, stream = { _, _ -> error("not asked") })
    val state = feed.await { it.events != null }
    assertEquals(0, state.events!!.size)
    assertEquals(0, state.machines)
  }

  @Test
  fun onlyTheFirstMachinesAreFollowedAndTheNewestEventsKept() = runBlocking {
    val many = (1..TalosEventsFeed.MAX_MACHINES + 3).map { "m%02d".format(it) to "10.0.0.$it" }
    val opened = CopyOnWriteArrayList<String>()
    val feed =
      TalosEventsFeed(
        scope,
        machines = { many },
        stream = { node, _ ->
          opened += node
          flow {
            repeat(TalosEventsFeed.KEPT + 20) { emit(event("$node-$it")) }
            awaitCancellation()
          }
        },
        batch = 10,
      )
    val state = feed.await { s -> s.events?.groupBy { it.machine }?.let { g -> g.size == TalosEventsFeed.MAX_MACHINES && g.values.all { it.size == TalosEventsFeed.KEPT } && g.values.all { it.last().event.id.endsWith("-${TalosEventsFeed.KEPT + 19}") } } == true }
    assertEquals(TalosEventsFeed.MAX_MACHINES + 3 to TalosEventsFeed.MAX_MACHINES, state.machines to state.followed)
    assertEquals(many.take(TalosEventsFeed.MAX_MACHINES).map { it.second }.toSet(), opened.toSet())
    val first = state.events!!.filter { it.machine == "m01" }
    assertEquals("10.0.0.1-20", first.first().event.id)
    assertNull(state.events.firstOrNull { it.machine == "m13" })
  }

  @Test
  fun machinesThatFailAlikeAreOnePartAndARoleIsNotAMachineThatDoesNotAnswer() {
    fun expired() = ReadFailure.of(GrpcException(16, "authentication handshake failed"))
    val role = ReadFailure.of(GrpcException(7, "not authorized"))
    val n = talosEventsNotice(mapOf("cp1" to expired(), "cp2" to expired(), "w1" to role), machines = 6)!!
    assertEquals("No Talos events from 3 of 6 machines", n.title.en())
    assertEquals(listOf("cp1, cp2", "w1"), n.parts.map { it.title.en() })
    assertEquals(listOf(Tone.CRITICAL, Tone.NEUTRAL), n.parts.map { it.tone })
    assertEquals(Tone.CRITICAL, n.loudest)
    assertEquals(Glyph.PARTIAL, n.glyph)
    assertEquals(listOf(Fix.TALOS_SETTINGS), n.fixes)
    assertEquals(null, talosEventsNotice(emptyMap(), 6))
  }

  @Test
  fun aMachineThatIsDownWhileOthersAnswerOffersNoTalosSettings() {
    fun down() = ReadFailure.of(java.net.ConnectException("failed to connect to /10.0.0.5 (port 50000) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)"))
    val expired = ReadFailure.of(GrpcException(16, "authentication handshake failed"))
    // One machine down among six: the talosconfig's address is not the cause.
    val one = talosEventsNotice(mapOf("w1" to down()), machines = 6)!!
    assertEquals(FailureKind.REFUSED, down().kind)
    assertEquals(false, Fix.TALOS_SETTINGS in one.fixes)
    // Every followed machine refuses: the address may be.
    assertEquals(listOf(Fix.TALOS_SETTINGS), talosEventsNotice(mapOf("w1" to down(), "w2" to down()), machines = 2)!!.fixes.filter { it == Fix.TALOS_SETTINGS })
    // The loudest part leads.
    assertEquals(listOf("cp1", "a1"), talosEventsNotice(mapOf("a1" to down(), "cp1" to expired), machines = 6)!!.parts.map { it.title.en() })
  }

  @Test
  fun aTalosFailureOfNoKnownKindKeepsItsKindAndItsFewWords() = runBlocking {
    val feed =
      TalosEventsFeed(
        scope,
        machines = { listOf("cp1" to "10.0.0.1") },
        stream = { _, _ -> flow<TalosEvent> { throw GrpcException(13, "rpc error: code = Internal desc = boom") } },
        batch = 10,
      )
    val broken = feed.await { it.problems.isNotEmpty() }
    val problem = broken.problems.getValue("cp1")
    assertEquals(FailureKind.OTHER, problem.kind)
    assertEquals(grpcFailure(13, "rpc error: code = Internal desc = boom").en(), problem.sentence.en())
    assertEquals("rpc error: code = Internal desc = boom", problem.said.en())
  }
}
