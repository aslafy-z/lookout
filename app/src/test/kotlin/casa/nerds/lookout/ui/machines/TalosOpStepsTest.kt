package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Confirmed
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.TalosUnanswered
import casa.nerds.lookout.data.WriteGate
import casa.nerds.lookout.data.freshProof
import casa.nerds.lookout.talos.QuorumVerdict
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.UnlockException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The order of a call to a machine, with a phone, a cluster and a machine that write down what is asked of them. */
class TalosOpStepsTest {
  private val log = mutableListOf<String>()
  private val safe = QuorumVerdict.Safe(raw("safe"))
  private val whole = QuorumVerdict.WholeCluster(raw("only member"))
  private val refused = QuorumVerdict.Refused(raw("no quorum"))

  private inner class Doors(
    var unlocks: Boolean = true,
    private val elsewhere: Boolean = false,
    /** How each drain ends, in order. */
    private val drains: MutableList<Boolean> = mutableListOf(true),
    private val verdict: QuorumVerdict = safe,
    private val fails: Boolean = false,
    private val loses: Boolean = false,
    /** The step that never ends. */
    private val hangs: String? = null,
  ) : TalosOpDoors {
    val reached = CompletableDeferred<Unit>()
    private val gate = WriteGate { false }

    private suspend fun step(name: String) {
      log += name
      if (name == hangs) {
        reached.complete(Unit)
        CompletableDeferred<Unit>().await()
      }
    }

    override suspend fun unlock(): Proof {
      step("unlock")
      if (!unlocks) throw UnlockException(txt(R.string.unlock_not_confirmed))
      return freshProof()
    }

    override suspend fun confirmed(proof: Proof, operation: suspend (Confirmed) -> Unit) = gate.confirmed(proof) { operation(it) }

    override suspend fun check() {
      step("check")
      if (elsewhere) throw TxtException(raw("another machine"))
    }

    override suspend fun drain(withBare: Boolean, proof: Confirmed, again: List<String>): Boolean {
      step((listOf("drain") + again).joinToString(" "))
      return drains.removeAt(0)
    }

    override suspend fun quorum(): QuorumVerdict {
      step("quorum")
      return verdict
    }

    override suspend fun send(proof: Confirmed): Txt {
      step("send")
      if (fails) throw TxtException(raw("connection lost"))
      if (loses) throw TalosUnanswered()
      return raw("rebooting")
    }
  }

  private suspend fun TalosOpSteps.go(drainFirst: Boolean = true, allDown: Boolean = false, again: List<String> = emptyList()) = run(drainFirst, withBare = false, allDown = allDown, again = again)

  @Test
  fun aRebootUnlocksOnceChecksTheMachineDrainsCountsEtcdAndSends() = runTest {
    val steps = TalosOpSteps(Doors(), guarded = true)
    steps.go()
    assertEquals(listOf("unlock", "check", "drain", "quorum", "send"), log)
    assertEquals(TalosOpState(verdict = safe, drainStarted = true, result = raw("rebooting")), steps.state.value)
  }

  @Test
  fun withoutADrainNorAGuardTheCallFollowsTheUnlock() = runTest {
    val steps = TalosOpSteps(Doors(), guarded = false)
    steps.readQuorum()
    steps.go(drainFirst = false)
    assertEquals(listOf("unlock", "send"), log)
    assertFalse(steps.state.value.drainStarted)
  }

  @Test
  fun aNodeIsNotDrainedForAnotherMachine() = runTest {
    val steps = TalosOpSteps(Doors(elsewhere = true), guarded = true)
    steps.go()
    assertEquals(listOf("unlock", "check"), log)
    assertEquals(TalosOpState(error = raw("another machine"), failure = raw("another machine")), steps.state.value)
  }

  @Test
  fun aDrainThatLeavesPodsKeepsTheCallAndTheNextAttemptTakesItUp() = runTest {
    val steps = TalosOpSteps(Doors(drains = mutableListOf(false, true)), guarded = true)
    steps.go()
    assertEquals(listOf("unlock", "check", "drain"), log)
    assertEquals(txt(R.string.talos_op_drain_incomplete), steps.state.value.error)
    assertNull(steps.state.value.failure)
    log.clear()
    steps.go(again = listOf("uid-1"))
    assertEquals(listOf("unlock", "check", "drain uid-1", "quorum", "send"), log)
    assertNull(steps.state.value.error)
  }

  @Test
  fun etcdCountedAfterTheDrainKeepsTheCall() = runTest {
    val steps = TalosOpSteps(Doors(verdict = refused), guarded = true)
    steps.go(allDown = true)
    assertEquals(listOf("unlock", "check", "drain", "quorum"), log)
    assertEquals(txt(R.string.talos_op_quorum_changed), steps.state.value.error)
    assertEquals(refused, steps.state.value.verdict)
  }

  @Test
  fun theOnlyMemberOfEtcdGoesDownOnlyWhenAccepted() = runTest {
    TalosOpSteps(Doors(verdict = whole), guarded = true).go(drainFirst = false)
    assertEquals(listOf("unlock", "quorum"), log)
    log.clear()
    TalosOpSteps(Doors(verdict = whole), guarded = true).go(drainFirst = false, allDown = true)
    assertEquals(listOf("unlock", "quorum", "send"), log)
  }

  @Test
  fun anUnlockNotGivenSendsNothingAndLeavesHowTheDrainEnded() = runTest {
    val doors = Doors(unlocks = false, drains = mutableListOf(false))
    val steps = TalosOpSteps(doors, guarded = true)
    steps.go()
    assertEquals(listOf("unlock"), log)
    assertEquals(txt(R.string.unlock_not_confirmed), steps.state.value.error)
    doors.unlocks = true
    steps.go()
    val ended = steps.state.value
    doors.unlocks = false
    steps.go()
    assertEquals(ended, steps.state.value)
  }

  @Test
  fun aCallThatFailsIsToldAsAFailure() = runTest {
    val steps = TalosOpSteps(Doors(fails = true), guarded = false)
    steps.go()
    assertEquals(TalosOpState(drainStarted = true, error = raw("connection lost"), failure = raw("connection lost")), steps.state.value)
  }

  @Test
  fun aSheetClosesOnTheAnswerAndStaysForWhatWasNotDone() = runTest {
    suspend fun taken(doors: Doors) = TalosOpSteps(doors, guarded = true).apply { go() }.state.value.taken
    assertTrue(taken(Doors()))
    assertFalse("not unlocked", taken(Doors(unlocks = false)))
    assertFalse("pods are left", taken(Doors(drains = mutableListOf(false))))
    assertFalse("etcd would not hold", taken(Doors(verdict = refused)))
    assertFalse("refused", taken(Doors(fails = true)))
    assertFalse("no answer", taken(Doors(loses = true)))
  }

  @Test
  fun aCallWhoseAnswerIsLostIsNotSentAgain() = runTest {
    val steps = TalosOpSteps(Doors(loses = true), guarded = true)
    steps.go(drainFirst = false)
    assertTrue(steps.state.value.unanswered)
    assertNull(steps.state.value.result)
  }

  @Test
  fun aStopEndsADrainAndNothingIsSent() = runTest {
    val doors = Doors(hangs = "drain")
    val steps = TalosOpSteps(doors, guarded = true)
    val attempt = async { steps.go() }
    doors.reached.await()
    assertTrue(steps.stop())
    attempt.cancelAndJoin()
    assertEquals(listOf("unlock", "check", "drain"), log)
    assertEquals(TalosOpState(drainStarted = true, stopped = true), steps.state.value)
  }

  @Test
  fun aStopChangesNothingDuringTheUnlockNorOnceTheCallIsOnItsWay() = runTest {
    for (step in listOf("unlock", "send")) {
      val doors = Doors(hangs = step)
      val steps = TalosOpSteps(doors, guarded = false)
      val attempt = async { steps.go() }
      doors.reached.await()
      assertFalse(step, steps.stop())
      assertFalse(step, steps.state.value.stopped)
      attempt.cancelAndJoin()
    }
  }
}
