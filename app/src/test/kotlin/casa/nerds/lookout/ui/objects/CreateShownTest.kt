package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.CreateProblem
import casa.nerds.lookout.kube.CreateRead
import casa.nerds.lookout.kube.SchemaSkeleton.Hint
import casa.nerds.lookout.kube.YamlCreate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateShownTest {

  private val ghosts = YamlGhosts(mapOf("  - port:" to Hint("port", "<port>")))
  private val skeleton = "apiVersion: v1\nkind: Service\nmetadata:\n  name: web\nspec:\n  ports:\n  - port: \n"

  private fun shown(text: String, asked: Boolean) = CreateShown.of(YamlCreate.read(text, null, "shop"), ghosts.of(text).firstOrNull(), asked)

  @Test
  fun anEmptyValueIsAHintUntilReviewIsTapped() {
    val opened = shown(skeleton, asked = false)
    assertNull(opened.problem)
    assertNull(opened.empty)
    assertEquals(7, opened.hintLine)
    assertTrue(opened.canReview)
    assertEquals(7, opened.stop)
  }

  @Test
  fun reviewWithAnEmptyValueLeftShowsTheProblemAndStopsThere() {
    val shown = shown(skeleton, asked = true)
    assertEquals("port", shown.empty?.field)
    assertNull(shown.hintLine)
    // Review only moves the cursor: nothing with a value left empty is ever reviewed.
    assertEquals(7, shown.stop)
  }

  @Test
  fun aFilledTextGoesOnAndAnyOtherProblemTurnsReviewOff() {
    val filled = shown(skeleton.replace("port: ", "port: 80"), asked = true)
    assertTrue(filled.canReview)
    assertNull(filled.stop)
    assertNull(filled.problem)
    assertNull(filled.empty)
    val missing = CreateShown.of(YamlCreate.read("apiVersion: v1\nkind: Service\nmetadata:\n  name: \n", null, "shop"), null, asked = false)
    assertTrue(missing.problem?.problem is CreateProblem.Missing)
    assertFalse(missing.canReview)
    assertFalse(CreateShown.of(CreateRead.Ok(emptyList()), null, asked = false).canReview)
  }

  @Test
  fun aTextThatIsNotYamlSaysSoBeforeAnEmptyValue() {
    val shown = shown(skeleton + "  bad: [\n", asked = false)
    assertTrue(shown.problem?.problem is CreateProblem.Yaml)
    assertFalse(shown.canReview)
  }
}
