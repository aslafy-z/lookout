package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.CreateProblem
import casa.nerds.lookout.kube.CreateRead
import casa.nerds.lookout.kube.YamlCreate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateShownTest {

  private val skeleton = "apiVersion: v1\nkind: Service\nmetadata:\n  name: web\nspec:\n  ports:\n  - port: <port>\n"

  @Test
  fun aPlaceholderIsAHintUntilReviewIsTapped() {
    val read = YamlCreate.read(skeleton, null, "shop")
    val opened = CreateShown.of(read, asked = false)
    assertNull(opened.problem)
    assertEquals(7, opened.placeholderLine)
    assertTrue(opened.canReview)
    assertEquals(7, opened.stop)
  }

  @Test
  fun reviewWithAPlaceholderLeftShowsTheProblemAndStopsThere() {
    val shown = CreateShown.of(YamlCreate.read(skeleton, null, "shop"), asked = true)
    assertEquals(CreateProblem.Placeholder("<port>"), shown.problem?.problem)
    assertNull(shown.placeholderLine)
    // Review only moves the cursor: nothing with a placeholder is ever reviewed.
    assertEquals(7, shown.stop)
  }

  @Test
  fun anyOtherProblemTurnsReviewOffAndAFilledTextGoesOn() {
    val missing = CreateShown.of(YamlCreate.read("apiVersion: v1\nkind: Service\nmetadata:\n  name: \n", null, "shop"), asked = false)
    assertTrue(missing.problem?.problem is CreateProblem.Missing)
    assertFalse(missing.canReview)
    val filled = CreateShown.of(YamlCreate.read(skeleton.replace("<port>", "80"), null, "shop"), asked = true)
    assertTrue(filled.canReview)
    assertNull(filled.stop)
    assertNull(filled.problem)
    assertFalse(CreateShown.of(CreateRead.Ok(emptyList()), asked = false).canReview)
  }
}
