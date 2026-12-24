package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LastActionTest {
  private val last = LastAction()

  @Test
  fun aChangeOfAWorkloadIsOnlySentUntilItIsReadAgain() = runTest {
    val rolls = CompletableDeferred<Boolean>()
    launch { last.sent("web", "Done: web") { rolls.await() } }
    runCurrent()
    assertEquals(ActionNotices.info(txt(R.string.write_sent, "web")), last.notice)
    rolls.complete(false)
    runCurrent()
    assertEquals(ActionNotices.done(raw("Done: web")), last.notice)
  }

  @Test
  fun aRolloutHasItsBlockToTellTheRest() = runTest {
    last.sent("web", "Done: web") { true }
    assertNull(last.notice)
  }

  @Test
  fun aNewerAnswerStays() = runTest {
    val rolls = CompletableDeferred<Boolean>()
    launch { last.sent("web", "Done: web") { rolls.await() } }
    runCurrent()
    val failed = ActionNotices.failed(raw("no"))
    last.told(failed)
    rolls.complete(false)
    runCurrent()
    assertEquals(failed, last.notice)
  }

  @Test
  fun whatStillRunsIsThereOnTheWayBack() = runTest {
    val back = CompletableDeferred<Unit>()
    val accepted = ActionNotices.info(raw("accepted"))
    launch {
      last.until(accepted) {
        back.await()
        ActionNotices.done(raw("back"))
      }
    }
    runCurrent()
    last.left()
    assertEquals(accepted, last.notice)
    last.shown()
    back.complete(Unit)
    runCurrent()
    assertEquals(ActionNotices.done(raw("back")), last.notice)
  }

  @Test
  fun aGoodEndIsNotToldToAPageThatIsAway() = runTest {
    last.left()
    last.until(ActionNotices.info(raw("accepted"))) { ActionNotices.done(raw("back")) }
    assertNull(last.notice)
    last.until(ActionNotices.info(raw("accepted"))) { ActionNotices.unsettled(raw("not back")) }
    assertEquals(ActionNotices.unsettled(raw("not back")), last.notice)
  }

  @Test
  fun whatStillAsksForSomethingIsThereOnTheWayBack() {
    last.told(ActionNotices.done(raw("Done: web")))
    last.left()
    assertNull(last.notice)

    val held = ActionNotices.partial(raw("2 pods left"))
    val budget = Ref("PodDisruptionBudget", "media", "web", "policy")
    last.told(held, heldBy = budget)
    last.left()
    assertEquals(Tone.CAUTION, last.notice?.tone)
    assertEquals(budget, last.heldBy)
  }
}
