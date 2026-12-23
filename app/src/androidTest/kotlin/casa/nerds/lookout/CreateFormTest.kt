package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import casa.nerds.lookout.kube.CreateForm
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.ui.objects.CreateFormState
import casa.nerds.lookout.ui.objects.CreateFormWindow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CreateFormTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val image = CreateForm.Field(listOf("spec", "image"), "image", ValueType.TEXT)
  private val replicas = CreateForm.Field(listOf("spec", "replicas"), "replicas", ValueType.INTEGER, optional = true, default = "1")
  private val state = CreateFormState()
  private var reviews = 0
  private var closed = 0

  private fun show() =
    rule.setContent {
      LookoutTheme(dark = false) {
        CreateFormWindow(ResourceTypes.forKind("Deployment")!!, "shop", listOf(CreateForm.NAME, image, replicas), state, onYaml = {}, onReview = { reviews++ }, onClose = { closed++ })
      }
    }

  private fun input(label: String) = rule.onNode(hasContentDescription(label) and hasSetTextAction())

  @Test
  fun reviewStopsOnTheFirstFieldLeftEmpty() {
    show()
    input("name").performTextInput("web")
    rule.onNodeWithText("Needs a value").assertDoesNotExist()
    rule.onNodeWithText("Review").performClick()
    rule.onNodeWithText("Needs a value").assertExists()
    input("image").assertIsFocused()
    assertEquals(0, reviews)
    input("image").performTextInput("nginx")
    rule.onNodeWithText("Review").performClick()
    assertEquals(1, reviews)
    assertEquals(mapOf(CreateForm.NAME.id to "web", image.id to "nginx"), state.typed)
  }

  @Test
  fun closingAsksOnlyOnceSomethingWasTyped() {
    show()
    rule.onNode(hasContentDescription("Close the form")).performClick()
    assertEquals(1, closed)
    input("name").performTextInput("web")
    rule.onNode(hasContentDescription("Close the form")).performClick()
    rule.onNodeWithText("Discard what you typed?").assertExists()
    assertEquals(1, closed)
  }
}
