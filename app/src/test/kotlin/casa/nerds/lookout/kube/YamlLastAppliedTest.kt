package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An object made with `kubectl apply`: the manifest it keeps in an annotation is hidden in the editor and never sent as the word that hides it. */
class YamlLastAppliedTest {

  private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

  private fun config(annotations: String) = obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"web","namespace":"shop","resourceVersion":"7"$annotations},"data":{"mode":"slow"}}""")

  private val applied = config(""","annotations":{"${YamlView.LAST_APPLIED}":"{\"data\":{\"mode\":\"slow\"}}\n"}""")

  private fun edited(now: JsonObject, change: (String) -> String): JsonObject {
    val base = YamlEdit.clean(now)
    return (YamlEdit.read(change(YamlEdit.write(base)), base) as YamlRead.Ok).obj
  }

  @Test
  fun aTextLeftAsItIsReadsBackAsTheObject() {
    assertEquals(YamlEdit.clean(applied), edited(applied) { it })
  }

  @Test
  fun anotherFieldChangedLeavesTheAnnotationOutOfThePatch() {
    val patch = YamlEdit.patch(applied, YamlEdit.clean(applied), edited(applied) { it.replace("slow", "fast") })
    assertTrue(patch.body, "/data/mode" in patch.body)
    assertFalse(patch.body, YamlView.HIDDEN in patch.body || "last-applied" in patch.body)
  }

  @Test
  fun theAnnotationCanBeTakenOffOrWritten() {
    val word = Regex("\"?${YamlView.HIDDEN}\"?")
    val off = edited(applied) { it.replace(Regex("  annotations:\n.*\n"), "") }
    assertEquals(YamlEdit.clean(config("")), off)
    assertEquals(YamlEdit.clean(config(""","annotations":{"${YamlView.LAST_APPLIED}":"{}"}""")), edited(applied) { it.replace(word, "'{}'") })
  }

  @Test
  fun theWordPastedFromAnotherObjectIsNotWritten() {
    val bare = config("")
    assertEquals(YamlEdit.clean(bare), edited(bare) { YamlEdit.write(YamlEdit.clean(applied)) })
    val noted = config(""","annotations":{"note":"kept"}""")
    assertEquals(YamlEdit.clean(noted), edited(noted) { it.replace("    note:", "    ${YamlView.LAST_APPLIED}: ${YamlView.HIDDEN}\n    note:") })
  }

  @Test
  fun aNewObjectFromTheEditorsTextDoesNotCarryTheWord() {
    val made = (YamlCreate.read(YamlEdit.write(YamlEdit.clean(applied)), null, "shop") as CreateRead.Ok).objects.single()
    assertFalse(YamlCreate.body(made.obj), YamlView.HIDDEN in YamlCreate.body(made.obj))
  }
}
