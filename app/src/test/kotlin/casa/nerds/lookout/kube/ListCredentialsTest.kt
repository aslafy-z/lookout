package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Credentials held by the items of a list, as the triggers of a ScaledObject hold them: each keeps to its item, wherever it goes. */
class ListCredentialsTest {

  private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun scaler(vararg triggers: String): JsonObject =
    obj(
      """{"apiVersion":"keda.sh/v1alpha1","kind":"ScaledObject","metadata":{"name":"orders","namespace":"shop","resourceVersion":"7"},
        "spec":{"maxReplicaCount":5,"triggers":[${triggers.joinToString()}]}}"""
    )

  private fun queue(name: String, more: String) = """{"type":"rabbitmq","metadata":{"queueName":"$name",$more}}"""

  private val first = "amqp://shop:not-a-real-one@first"
  private val second = "amqp://shop:not-a-real-two@second"

  private val two = scaler(queue("orders", """"host":"$first""""), queue("invoices", """"host":"$second""""))
  private val base = YamlEdit.clean(two)

  private fun host(item: Int) = listOf("spec", "triggers", "$item", "metadata", "host")

  /** The text of the editor with [triggers] as its last lines. */
  private fun text(vararg triggers: String) =
    "apiVersion: keda.sh/v1alpha1\nkind: ScaledObject\nmetadata:\n  name: orders\n  namespace: shop\nspec:\n  maxReplicaCount: 5\n  triggers:\n" + triggers.joinToString("")

  private fun typed(name: String, host: String) = "  - type: rabbitmq\n    metadata:\n      queueName: $name\n      host: \"$host\"\n"

  private fun ok(text: String): JsonObject = (YamlEdit.read(text, base) as YamlRead.Ok).obj

  @Test
  fun theyAreHiddenAndTheEditorSaysOfWhichItem() {
    val shown = YamlView.render(two)
    assertFalse(shown.contains("not-a-real"))
    assertTrue(shown, "<hidden, item 1>" in shown && "<hidden, item 2>" in shown)
    assertTrue(YamlView.render(two, redact = false).contains("not-a-real-two"))
    val text = YamlEdit.write(base)
    assertFalse(text.contains("not-a-real"))
    assertTrue(text, "<hidden, item 1>" in text && "<hidden, item 2>" in text)
    assertEquals(base, ok(text))
  }

  @Test
  fun anItemTakenOutLeavesTheOthersTheirOwn() {
    val edited = ok(text(typed("invoices", "<hidden, item 2>")))
    assertEquals(JsonPrimitive(second), InlineCredentials.at(edited, host(0)))
    val patch = ObjectEdits.change(two, edited)
    assertTrue(patch.body, "/spec/triggers/0" in patch.body && "not-a-real" !in patch.body)
    val diff = YamlEdit.diff(two, edited)
    assertEquals(emptyList<DiffLine>(), diff.filter { it.mark == DiffMark.ADDED })
    assertTrue(diff.any { it.mark == DiffMark.REMOVED && "<hidden, item 1>" in it.text })
  }

  @Test
  fun itemsThatChangePlacesTakeTheirsWithThem() {
    val edited = ok(text(typed("invoices", "<hidden, item 2>"), typed("orders", "<hidden, item 1>")))
    assertEquals(listOf(second, first).map { JsonPrimitive(it) }, listOf(0, 1).map { InlineCredentials.at(edited, host(it)) })
    val patch = ObjectEdits.change(two, edited)
    assertFalse(patch.shown.contains("not-a-real"))
  }

  @Test
  fun anItemCopiedHasTheSame() {
    val edited = ok(text(typed("orders", "<hidden, item 1>"), typed("invoices", "<hidden, item 2>"), typed("refunds", "<hidden, item 2>")))
    assertEquals(listOf(first, second, second).map { JsonPrimitive(it) }, listOf(0, 1, 2).map { InlineCredentials.at(edited, host(it)) })
  }

  @Test
  fun aTextKeptOverANewerObjectMeansTheItemsItWasWrittenFrom() {
    val kept = text(typed("orders", "<hidden, item 1>"), typed("invoices", "<hidden, item 2>"))
    val moved = YamlEdit.clean(scaler(queue("invoices", """"host":"$second""""), queue("orders", """"host":"$first"""")))
    assertEquals(YamlRead.Ok(base), YamlEdit.read(kept, moved, written = base))
    val changed = YamlEdit.clean(scaler(queue("orders", """"host":"amqp://shop:not-a-real-three@first""""), queue("invoices", """"host":"$second"""")))
    assertEquals("its credential was changed meanwhile", YamlRead.Bad(12, YamlProblem.Hidden), YamlEdit.read(kept, changed, written = base))
  }

  @Test
  fun aFormTurnedToYamlNamesTheItemsOfTheObject() {
    val typed = "amqp://shop:not-a-real-three@third"
    val edited = YamlEdit.clean(scaler(queue("invoices", """"host":"$second""""), queue("refunds", """"host":"$typed"""")))
    val text = YamlEdit.write(edited, base)
    assertTrue(text, "<hidden, item 2>" in text && "<hidden, item 1>" !in text && typed in text)
    assertEquals(edited, ok(text))
  }

  @Test
  fun aWordWithoutItsItemIsRefusedInAList() {
    assertEquals("it may be that of the item taken out", YamlRead.Bad(12, YamlProblem.Hidden), YamlEdit.read(text(typed("invoices", "<hidden>")), base))
    assertEquals("copied from the changes", YamlRead.Bad(12, YamlProblem.Hidden), YamlEdit.read(text(typed("orders", "<hidden, new value>"), typed("invoices", "<hidden, item 2>")), base))
    val braces = text("  - {type: rabbitmq, metadata: {queueName: invoices, host: <hidden, item 2>}}\n")
    assertEquals("cut at its comma", YamlRead.Bad(9, YamlProblem.Hidden), YamlEdit.read(braces, base))
  }

  @Test
  fun aWordThatStandsForNothingIsRefused() {
    val lost = text(typed("orders", "<hidden, item 1>"), typed("invoices", "<hidden, item 3>"))
    assertEquals(YamlRead.Bad(16, YamlProblem.Hidden), YamlEdit.read(lost, base))
    val renamed = text(typed("orders", "<hidden, item 1>").replace("host:", "password:"), typed("invoices", "<hidden, item 2>"))
    assertEquals("under a key the item does not have", YamlRead.Bad(12, YamlProblem.Hidden), YamlEdit.read(renamed, base))
    val told = text(typed("<hidden, item 1>", "<hidden, item 1>"), typed("invoices", "<hidden, item 2>"))
    assertEquals("under a key that shows its value", YamlRead.Bad(11, YamlProblem.Hidden), YamlEdit.read(told, base))
    val catalog = ApiCatalog(listOf(ApiKind(ResourceType("ScaledObject", "keda.sh", "v1alpha1", "scaledobjects", namespaced = true), "scaledobject", emptyList())))
    assertEquals(CreateRead.Bad(12, 1, CreateProblem.Yaml(YamlProblem.Hidden)), YamlCreate.read(text(typed("orders", "<hidden>")), catalog, "shop"))
  }

  @Test
  fun theCredentialOfANewItemIsSentButNotShown() {
    val bare = scaler(queue("orders", """"hostFromEnv":"BROKER""""))
    assertFalse(InlineCredentials.holds(bare))
    val patch = ObjectEdits.change(bare, scaler(queue("orders", """"hostFromEnv":"BROKER""""), queue("invoices", """"host":"$second"""")))
    assertTrue(patch.body.contains("not-a-real-two"))
    assertFalse(patch.shown.contains("not-a-real"))
    val set = ObjectEdits.change(bare, scaler(queue("orders", """"host":"$first"""")))
    assertTrue(set.body.contains("not-a-real-one"))
    assertFalse(set.shown.contains("not-a-real"))
  }

  @Test
  fun theCopyKubectlKeepsIsHiddenWhileItHoldsOne() {
    fun applied(then: JsonObject): JsonObject {
      val now = scaler(queue("orders", """"hostFromEnv":"BROKER""""))
      val annotations = JsonObject(mapOf(YamlView.LAST_APPLIED to JsonPrimitive(then.toString())))
      return JsonObject(now + ("metadata" to JsonObject(now.getValue("metadata").jsonObject + ("annotations" to annotations))))
    }
    val earlier = applied(two)
    assertTrue(InlineCredentials.holds(earlier))
    assertFalse(YamlView.render(earlier).contains("not-a-real"))
    assertFalse(YamlEdit.write(YamlEdit.clean(earlier)).contains("not-a-real"))
    assertFalse(InlineCredentials.holds(applied(scaler(queue("orders", """"hostFromEnv":"BROKER"""")))))
  }

  @Test
  fun aCopyLeavesThemOutOfEachItem() {
    val copy = YamlCreate.duplicate(two)
    assertNull(InlineCredentials.at(copy, host(0)))
    assertNull(InlineCredentials.at(copy, host(1)))
    assertEquals(JsonPrimitive("invoices"), InlineCredentials.at(copy, host(1).dropLast(1) + "queueName"))
    assertEquals("spec.triggers[1].metadata.host", InlineCredentials.text(host(1)))
  }

  @Test
  fun theFormLeavesThemOut() {
    val schemas =
      """{"components":{"schemas":{"sh.keda.v1alpha1.ScaledObject":{"type":"object","x-kubernetes-group-version-kind":[{"group":"keda.sh","kind":"ScaledObject","version":"v1alpha1"}],
        "properties":{"spec":{"type":"object","properties":{"maxReplicaCount":{"type":"integer"},"triggers":{"type":"array","items":{"type":"object",
          "properties":{"type":{"type":"string"},"metadata":{"type":"object","additionalProperties":{"type":"string"}}}}}}}}}}}}"""
    val schema = KindSchemas.fromOpenApi(OpenApiIndex.of(schemas)!!, "keda.sh", "v1alpha1", "ScaledObject")!!
    val form = EditForm.of(ResourceType("ScaledObject", "keda.sh", "v1alpha1", "scaledobjects", namespaced = true), schema, two)!!
    assertTrue(form.typed.toString(), "invoices" in form.typed.values && form.typed.values.none { "not-a-real" in it })
  }
}
