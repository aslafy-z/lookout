package casa.nerds.lookout.talos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CosiWatchTest {
  private fun r(id: String, spec: String = "") = CosiResource(id, spec)

  @Test
  fun aListIsNotReadyBeforeTheServerHasSentWhatExists() {
    val bootstrapping = CosiWatchState().fold(listOf(CosiEvent.Put(r("eth0")), CosiEvent.Put(r("lo"))))
    assertFalse(bootstrapping.ready)
    val ready = bootstrapping.fold(listOf(CosiEvent.Bootstrapped))
    assertTrue(ready.ready)
    assertEquals(listOf("eth0", "lo"), ready.list.map { it.id })
  }

  @Test
  fun anEmptyTypeIsReadyWithNothing() {
    val state = CosiWatchState().fold(listOf(CosiEvent.Bootstrapped))
    assertTrue(state.ready)
    assertTrue(state.list.isEmpty())
  }

  @Test
  fun changesReplaceAndRemoveById() {
    val start = CosiWatchState().fold(listOf(CosiEvent.Put(r("b", "up: false\n")), CosiEvent.Put(r("a")), CosiEvent.Bootstrapped))
    val next = start.fold(listOf(CosiEvent.Put(r("b", "up: true\n")), CosiEvent.Gone("a"), CosiEvent.Put(r("c"))))
    assertEquals(listOf("b", "c"), next.list.map { it.id })
    assertEquals("up: true\n", next.resources.getValue("b").yamlSpec)
    // The state folded from is left as it was: a screen may still be showing it.
    assertEquals(listOf("a", "b"), start.list.map { it.id })
  }

  @Test
  fun eventsOfOneBatchApplyInOrder() {
    val state = CosiWatchState().fold(listOf(CosiEvent.Bootstrapped, CosiEvent.Put(r("a", "v: 1\n")), CosiEvent.Gone("a"), CosiEvent.Put(r("a", "v: 2\n"))))
    assertEquals("v: 2\n", state.list.single().yamlSpec)
  }

  @Test
  fun removingWhatIsNotThereChangesNothing() {
    val state = CosiWatchState().fold(listOf(CosiEvent.Bootstrapped, CosiEvent.Gone("ghost")))
    assertTrue(state.ready)
    assertTrue(state.list.isEmpty())
  }

  @Test
  fun oneResourceIsReadyFromItsFirstEvent() {
    val there = CosiWatchState(single = true).fold(listOf(CosiEvent.Put(r("machine"))))
    assertTrue(there.ready)
    assertEquals("machine", there.resources["machine"]?.id)
  }

  @Test
  fun oneResourceThatDoesNotExistIsReadyAndAbsent() {
    val absent = CosiWatchState(single = true).fold(listOf(CosiEvent.Gone("machine")))
    assertTrue(absent.ready)
    assertNull(absent.resources["machine"])
  }

  @Test
  fun oneResourceComesBackAfterItWent() {
    val state = CosiWatchState(single = true).fold(listOf(CosiEvent.Put(r("x")))).fold(listOf(CosiEvent.Gone("x"))).fold(listOf(CosiEvent.Put(r("x", "back: true\n"))))
    assertEquals("back: true\n", state.resources["x"]?.yamlSpec)
  }

  @Test
  fun aFailureTheServerReportsEndsTheFold() {
    val e = assertThrows(CosiWatchFailed::class.java) { CosiWatchState().fold(listOf(CosiEvent.Put(r("a")), CosiEvent.Failed("buffer overrun"))) }
    assertEquals("buffer overrun", e.message)
  }

  @Test
  fun noEventsGiveTheSameState() {
    val state = CosiWatchState().fold(listOf(CosiEvent.Bootstrapped))
    assertSame(state, state.fold(emptyList()))
  }
}
