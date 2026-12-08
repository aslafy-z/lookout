package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.raw
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class StoreCircuitTest {
  private var now = 1_000_000L
  private val circuit = StoreCircuit { now }
  private var asked = 0

  private suspend fun answers(store: String = "vm") = circuit.call(store) { asked++; "ok" }

  private suspend fun timesOut(store: String = "vm", after: Long = 8_000) =
    runCatching {
      circuit.call(store) {
        asked++
        now += after
        throw StoreUnreachable(raw("VictoriaMetrics did not answer within 8 s"))
      }
    }

  @Test
  fun theFirstReadThatGetsNoAnswerSparesTheOthersTheirWait() = runBlocking {
    assertNull(circuit.down.value)
    timesOut()
    assertEquals(StoreDown("vm", raw("VictoriaMetrics did not answer within 8 s"), now), circuit.down.value)
    // The four charts behind it fail at once, with the same words, without asking.
    repeat(4) {
      try {
        answers()
        fail("the read went through")
      } catch (e: StoreUnreachable) {
        assertEquals("VictoriaMetrics did not answer within 8 s", e.message)
      }
    }
    assertEquals(1, asked)
  }

  @Test
  fun theStoreIsAskedAgainOnceTheHoldIsOverAndAnAnswerClearsTheMark() = runBlocking {
    timesOut()
    now += StoreCircuit.HOLD_MS - 1
    assertEquals(true, runCatching { answers() }.isFailure)
    now += 1
    assertEquals("ok", answers())
    assertNull(circuit.down.value)
    assertEquals(2, asked)
  }

  @Test
  fun retryAsksAtOnceAndAReadBegunBeforeItDoesNotMarkTheStoreAgain() = runBlocking {
    val release = CompletableDeferred<Unit>()
    val straggler = async { runCatching { circuit.call("vm") { release.await(); throw StoreUnreachable(raw("late")) } } }
    // Suspended in its read when the other one finds the store down.
    yield()
    timesOut()
    circuit.retry()
    assertNull(circuit.down.value)
    release.complete(Unit)
    straggler.await()
    assertNull(circuit.down.value)
    assertEquals("ok", answers())
  }

  @Test
  fun oneSlowQueryNextToAnAnswerLeavesTheStoreUp() = runBlocking {
    val release = CompletableDeferred<Unit>()
    val slow = async { runCatching { circuit.call("vm") { release.await(); throw StoreUnreachable(raw("slow")) } } }
    // Suspended in its read: the other chart is answered meanwhile.
    yield()
    now += 100
    answers()
    now += 7_900
    release.complete(Unit)
    assertEquals("slow", slow.await().exceptionOrNull()?.message)
    assertNull(circuit.down.value)
  }

  @Test
  fun aQueryTheStoreRefusesAndAnotherStoreAreNotHeldBack() = runBlocking {
    // A bad query is that chart's own trouble.
    assertEquals(true, runCatching { circuit.call("vm") { throw IllegalStateException("bad query") } }.isFailure)
    assertNull(circuit.down.value)
    timesOut("vm")
    assertEquals("ok", answers("mimir"))
    assertEquals("vm", circuit.down.value?.store)
  }

  @Test
  fun anErrorTheStoreAnswersWithClearsTheMarkAndALostLinkDoesNot() = runBlocking {
    timesOut()
    now += StoreCircuit.HOLD_MS
    // The link to the API server failed: nothing is known about the store.
    val _ = runCatching { circuit.call("vm") { throw java.io.IOException("Failed to connect") } }
    assertEquals("vm", circuit.down.value?.store)
    now += StoreCircuit.HOLD_MS
    // The store answered 404 through the proxy: it is there.
    val _ = runCatching { circuit.call("vm") { throw casa.nerds.lookout.kube.KubeApiException(404, "not found") } }
    assertNull(circuit.down.value)
    timesOut()
    now += StoreCircuit.HOLD_MS
    val _ = runCatching { circuit.call("vm") { throw IllegalStateException("query failed") } }
    assertNull(circuit.down.value)
  }

  @Test
  fun aStoreIsToldApartByItsServiceAndItsTenant() {
    val mimir = Integration(IntegrationKind.MIMIR, raw(""), ServiceRef("mimir", "gateway", 80), headers = mapOf(Mimir.TENANT_HEADER to "a"))
    assertEquals(false, StoreCircuit.key(mimir) == StoreCircuit.key(mimir.copy(headers = mapOf(Mimir.TENANT_HEADER to "b"))))
    assertEquals(StoreCircuit.key(mimir), StoreCircuit.key(mimir.copy()))
  }
}
