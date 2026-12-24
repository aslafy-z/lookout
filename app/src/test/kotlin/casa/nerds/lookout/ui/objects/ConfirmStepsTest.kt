package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.NotUnlockedException
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.ReadOnlyException
import casa.nerds.lookout.data.Unlocked
import casa.nerds.lookout.data.WriteGate
import casa.nerds.lookout.integrations.VeleroWrites
import casa.nerds.lookout.kube.ScaleMovedException
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The order of the confirm sheet, with the gate [ClusterData.write][casa.nerds.lookout.data.ClusterData.write]
 * passes and a fake cluster that records what reached it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmStepsTest {
  private var readOnly = false
  private val gate = WriteGate { readOnly }

  /** What happened, in order: "unlock", then "dry <name>" or "send <name>" for each request that reached the cluster. */
  private val log = mutableListOf<String>()

  private val write: suspend (WriteAction, Boolean, Proof?) -> Sent = { action, dryRun, proof ->
    gate.write(dryRun, proof, now = NOW) {
      log += (if (dryRun) "dry " else "send ") + action.name
      Sent("PATCH", "/apis/apps/v1/namespaces/${action.namespace}/deployments/${action.name}", null)
    }
  }

  private fun unlocking(): suspend (WriteAction) -> Unlocked = {
    log += "unlock"
    Unlocked(NOW)
  }

  private val restart = WriteAction.Restart("Deployment", "shop", "web")
  private val delete = WriteAction.Delete("/api/v1/namespaces/shop/pods/web-0", "Pod", null, "shop", "web-0", "uid-1")

  @Test
  fun theDryRunComesFirstWithoutTheUnlockThenTheUnlockThenOneRequest() = runTest {
    val steps = ConfirmSteps(write, unlocking())
    steps.check(restart)
    assertEquals(listOf("dry web"), log)
    steps.send(restart)
    assertEquals(listOf("dry web", "unlock", "send web"), log)
  }

  @Test
  fun aRefusedUnlockSendsNothing() = runTest {
    val steps = ConfirmSteps(write) { throw UnlockException(txt(R.string.unlock_not_confirmed)) }
    steps.check(delete)
    assertTrue(runCatching { steps.send(delete) }.exceptionOrNull() is UnlockException)
    assertEquals(listOf("dry web-0"), log)
  }

  @Test
  fun leavingWhileTheUnlockIsAskedSendsNothing() = runTest {
    val answered = CompletableDeferred<Unlocked>()
    val steps = ConfirmSteps(write) { answered.await() }
    val sending = launch { steps.send(restart) }
    runCurrent()
    sending.cancel()
    answered.complete(Unlocked(NOW))
    runCurrent()
    assertEquals(emptyList<String>(), log)
  }

  @Test
  fun aReadOnlyClusterRefusesTheDryRunSoTheSheetCannotSend() = runTest {
    readOnly = true
    val steps = ConfirmSteps(write, unlocking())
    val check = runCatching { steps.check(restart) }
    assertTrue(check.exceptionOrNull() is ReadOnlyException)
    assertFalse(canSend(restart, passed = check.isSuccess, busy = false))
    // Sent anyway, the gate refuses it after the unlock: nothing reaches the cluster.
    assertTrue(runCatching { steps.send(delete) }.exceptionOrNull() is ReadOnlyException)
    assertEquals(listOf("unlock"), log)
  }

  @Test
  fun theSwitchTurnedReadOnlyAfterTheDryRunStillStopsTheSend() = runTest {
    val steps = ConfirmSteps(write, unlocking())
    steps.check(restart)
    readOnly = true
    assertTrue(runCatching { steps.send(restart) }.exceptionOrNull() is ReadOnlyException)
    assertEquals(listOf("dry web", "unlock"), log)
  }

  @Test
  fun aChangeNeverGoesWithoutAProofAndAProofSendsOnce() = runTest {
    // A sheet that skipped the unlock: the gate refuses, a delete as any other change.
    assertTrue(runCatching { write(delete, false, null) }.exceptionOrNull() is NotUnlockedException)
    assertTrue(runCatching { write(restart, false, null) }.exceptionOrNull() is NotUnlockedException)
    val proof = Unlocked(NOW)
    val steps = ConfirmSteps(write) { proof }
    steps.send(delete)
    // The same proof a second time: refused, the delete went once.
    assertTrue(runCatching { steps.send(delete) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(listOf("send web-0"), log)
  }

  @Test
  fun theSheetSendsOnlyAfterAPassedDryRunAndNotWhileARequestIsOut() {
    assertTrue(canSend(restart, passed = true, busy = false))
    assertFalse(canSend(restart, passed = false, busy = false))
    assertFalse(canSend(restart, passed = true, busy = true))
    // A scale to the count it has changes nothing.
    assertFalse(canSend(WriteAction.Scale("Deployment", "shop", "web", from = 3, to = 3), passed = true, busy = false))
    assertTrue(canSend(WriteAction.Scale("Deployment", "shop", "web", from = 3, to = 2), passed = true, busy = false))
    // Nor does a range left as it is.
    assertFalse(canSend(WriteAction.AutoscalerRange("shop", "web", 2, 4, 2, 4), passed = true, busy = false))
    assertTrue(canSend(WriteAction.AutoscalerRange("shop", "web", 2, 4, 2, 6), passed = true, busy = false))
    // Nor is a change sent before the person picked what it asks for.
    val restore = VeleroWrites.Restore("velero", "nightly", "nightly-1", namespaces = listOf("media", "shop"))
    assertFalse(canSend(restore, passed = true, busy = false))
    assertTrue(canSend(restore.copy(only = "shop"), passed = true, busy = false))
    // A change with no count to pick is never waiting for one.
    assertFalse(unmoved(restart))
  }

  @Test
  fun aScaleTheClusterMovedUnderStartsAgainFromTheLiveCount() {
    val asked = WriteAction.Scale("Deployment", "shop", "web", from = 3, to = 4)
    // Nothing is picked for the person: the count to send starts again at the live one.
    assertEquals(asked.copy(from = 10, to = 10), rebased(asked, ScaleMovedException(10, 3)))
    assertEquals(null, rebased(asked, IllegalStateException("refused")))
    assertEquals(null, rebased(restart, ScaleMovedException(10, 3)))
  }

  private companion object {
    const val NOW = 5_000L
  }
}
