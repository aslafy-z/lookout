package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import casa.nerds.lookout.kube.CreateForm
import casa.nerds.lookout.kube.Offer
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.ui.objects.CreateFormState
import casa.nerds.lookout.ui.objects.CreateFormWindow
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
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

  @Test
  fun aFieldIsAddedByShortcutAndByNameThenRemoved() {
    val text = """{"type":"object","properties":{"spec":{"type":"object","properties":{"image":{"type":"string"},"paused":{"type":"boolean"},"tier":{"type":"string"}}}}}"""
    val schema = KindSchema(Json.parseToJsonElement(text).jsonObject)
    val type = ResourceTypes.forKind("Service")!!
    rule.setContent { LookoutTheme(dark = false) { CreateFormWindow(type, "shop", listOf(CreateForm.NAME, image), state, onYaml = {}, onReview = { reviews++ }, onClose = { closed++ }, schema = schema) } }
    rule.onNodeWithText("tier").performScrollTo().performClick()
    input("tier").assertIsFocused()
    rule.onNodeWithText("Any field").performScrollTo().performClick()
    rule.waitUntil(5_000) { rule.onAllNodesWithText("boolean").fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("boolean").performClick()
    rule.waitForIdle()
    assertEquals(listOf("tier", "paused"), state.added.map { it.label })
    rule.onNode(hasContentDescription("Remove tier")).performScrollTo().performClick()
    assertEquals(listOf("paused"), state.added.map { it.label })
  }

  @Test
  fun aDefaultIsGrayInTheFieldAndAWrongTextIsTold() {
    show()
    rule.onNodeWithText("1").assertExists()
    input("name").performTextInput("Web")
    rule.waitUntil(5_000) { rule.onAllNodesWithText("Only a-z, 0-9, - and .").fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithText("Review").performClick()
    assertEquals(0, reviews)
  }

  @Test
  fun aFewChoicesAreButtonsMoreAreAMenuAndANamespaceIsPicked() {
    val few = CreateForm.Field(listOf("spec", "policy"), "policy", ValueType.CHOICE, listOf("Allow", "Forbid"), optional = true)
    val many = CreateForm.Field(listOf("spec", "tier"), "tier", ValueType.CHOICE, listOf("one", "two", "three", "four"))
    rule.setContent {
      LookoutTheme(dark = false) {
        CreateFormWindow(ResourceTypes.forKind("Deployment")!!, "", listOf(CreateForm.NAME, CreateForm.NAMESPACE, many, few), state, onYaml = {}, onReview = {}, onClose = {}, offers = { f -> if (f == CreateForm.NAMESPACE) listOf(Offer("kube-system"), Offer("shop")) else emptyList() })
      }
    }
    rule.onNodeWithText("Forbid").performClick()
    assertEquals("Forbid", state[few])
    rule.onNodeWithText("Forbid").performClick()
    assertEquals("", state[few])
    rule.onNode(hasContentDescription("tier")).performClick()
    rule.onNodeWithText("three").performClick()
    assertEquals("three", state[many])
    input("namespace").performClick()
    input("namespace").performTextInput("sh")
    rule.onNodeWithText("shop").performClick()
    assertEquals("shop", state[CreateForm.NAMESPACE])
    // A name typed whole closes the menu: nothing is left over the other fields.
    input("namespace").performTextReplacement("kube-system")
    rule.onNodeWithText("shop").assertDoesNotExist()
  }

  @Test
  fun theCursorStaysInAFieldWhenItsNamesArrive() {
    var names by mutableStateOf(emptyList<Offer>())
    rule.setContent {
      LookoutTheme(dark = false) {
        CreateFormWindow(ResourceTypes.forKind("Deployment")!!, "", listOf(CreateForm.NAME, CreateForm.NAMESPACE), state, onYaml = {}, onReview = {}, onClose = {}, offers = { f -> if (f == CreateForm.NAMESPACE) names else emptyList() })
      }
    }
    input("namespace").performClick()
    input("namespace").performTextInput("s")
    rule.runOnIdle { names = listOf(Offer("shop")) }
    rule.waitForIdle()
    input("namespace").assertIsFocused()
    input("namespace").performTextInput("h")
    rule.onNodeWithText("shop").performClick()
    assertEquals("shop", state[CreateForm.NAMESPACE])
  }

  @Test
  fun aListTakesOneWordAfterTheOther() {
    val verbs = CreateForm.Field(listOf("rules", "[0]", "verbs"), "verbs", ValueType.LIST)
    val words = listOf("get", "list", "watch").map { Offer(it) }
    rule.setContent {
      LookoutTheme(dark = false) {
        CreateFormWindow(ResourceTypes.forKind("Deployment")!!, "", listOf(CreateForm.NAME, verbs), state, onYaml = {}, onReview = {}, onClose = {}, offers = { f -> if (f == verbs) words else emptyList() })
      }
    }
    input("verbs").performClick()
    rule.onNodeWithText("get").performClick()
    rule.onNodeWithText("watch").performClick()
    assertEquals("get, watch", state[verbs])
    input("verbs").performTextInput(", l")
    rule.onNodeWithText("list").performClick()
    assertEquals("get, watch, list", state[verbs])
  }

  @Test
  fun anObjectPickedFromAnotherNamespaceBringsItsNamespace() {
    val parent = CreateForm.Field(listOf("spec", "parentRefs", "[0]", "name"), "parentRefs.name", ValueType.TEXT)
    val gateways = listOf(Offer("own", sets = mapOf("namespace" to "")), Offer("main", "gateway", mapOf("namespace" to "gateway")))
    rule.setContent {
      LookoutTheme(dark = false) {
        CreateFormWindow(ResourceTypes.forKind("HTTPRoute")!!, "shop", listOf(CreateForm.NAME, parent), state, onYaml = {}, onReview = {}, onClose = {}, offers = { f -> if (f == parent) gateways else emptyList() })
      }
    }
    input("parentRefs.name").performClick()
    rule.onNodeWithText("main").performClick()
    assertEquals("main", state[parent])
    assertEquals("gateway", state[state.added.single()])
    input("parentRefs.namespace").assertExists()
  }
}
