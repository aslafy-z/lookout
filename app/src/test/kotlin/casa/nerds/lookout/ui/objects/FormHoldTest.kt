package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.ObjectEdits
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormHoldTest {
  private fun live(team: String) = ObjectEdits.mark(Json.parseToJsonElement("""{"metadata":{"labels":{"team":"$team"}}}""").jsonObject, ObjectEdit.Meta(false, "team", null))

  @Test
  fun aValueChangedUnderWhatIsTypedIsNotReviewedUntilThePersonChooses() {
    val hold = FormHold(live("media"))
    hold.touched = true
    assertTrue(hold.reviewable(live("media")))
    assertFalse(hold.asks(live("media")))
    assertFalse("somebody else changed it", hold.reviewable(live("web")))
    assertTrue(hold.asks(live("web")))
    // Keep mine: over the value as it is now, and only that one.
    hold.take(live("web"))
    assertTrue(hold.reviewable(live("web")))
    assertFalse(hold.reviewable(live("home")))
  }

  @Test
  fun aFormNothingWasTypedInFollowsTheCluster() {
    val hold = FormHold(live("media"))
    assertTrue(hold.follows(live("web")))
    assertFalse(hold.asks(live("web")))
    hold.take(live("web"))
    assertFalse(hold.follows(live("web")))
  }
}
