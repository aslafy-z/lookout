package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.objects.createStart
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Secret edited whole: its values as text, and what is sent, shown and told of it. */
class SecretTextTest {
  private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

  /** `password` holds "not-a-real-one", `ca` two lines, `key` bytes that are no text, `odd` a base64 no encoder writes. */
  private val live =
    obj(
      """{"apiVersion":"v1","kind":"Secret","type":"Opaque","metadata":{"name":"db","namespace":"shop","resourceVersion":"7"},
        "data":{"password":"bm90LWEtcmVhbC1vbmU=","ca":"b25lCnR3bwo=","key":"/wD/","odd":"dh=="}}"""
    )
  private val base = YamlEdit.clean(live)
  private val open = SecretText.open(base)

  private fun typed(change: (String) -> String): JsonObject = SecretText.close((YamlEdit.read(change(YamlEdit.write(open)), open) as YamlRead.Ok).obj)

  @Test
  fun theValuesReadAsTextAndTheOthersStayInBase64() {
    assertEquals(obj("""{"password":"not-a-real-one","ca":"one\ntwo\n"}"""), open["stringData"])
    assertEquals(obj("""{"key":"/wD/","odd":"dh=="}"""), open["data"])
  }

  @Test
  fun nothingTypedIsTheSameSecret() {
    assertEquals(base, SecretText.close(open))
    assertEquals(base, typed { it })
    for (bare in listOf("""{"apiVersion":"v1","kind":"Secret"}""", """{"apiVersion":"v1","kind":"Secret","data":{}}""").map(::obj)) assertEquals(bare, SecretText.close(SecretText.open(bare)))
  }

  @Test
  fun aConfigMapIsLeftAsItIs() {
    val map = obj("""{"apiVersion":"v1","kind":"ConfigMap","data":{"a":"dg=="}}""")
    assertEquals(map, SecretText.open(map))
    assertEquals(map, SecretText.close(map))
  }

  @Test
  fun onlyTheValueChangedIsSentAndNoneIsShown() {
    val patch = YamlEdit.patch(live, base, typed { it.replace("not-a-real-one", "another-fake") })
    assertTrue(patch.body, ObjectEdits.encoded("another-fake") in patch.body && "stringData" !in patch.body && "/data/ca" !in patch.body)
    assertFalse(patch.shown, ObjectEdits.encoded("another-fake") in patch.shown || "another-fake" in patch.shown)
  }

  @Test
  fun aKeyTakenOutIsRemovedAndTheReviewHidesTheValues() {
    val to = typed { text -> text.lines().filterNot { "password" in it }.joinToString("\n") }
    assertEquals(setOf("ca", "key", "odd"), to.getValue("data").jsonObject.keys)
    val changed = typed { it.replace("not-a-real-one", "another-fake") }
    val said = YamlEdit.diff(live, changed).joinToString("\n") { it.toString() }
    assertTrue(said, "password" in said)
    for (value in listOf("not-a-real-one", "another-fake")) assertFalse(said, value in said || ObjectEdits.encoded(value) in said)
    assertFalse(WriteAction.EditYaml("/api/v1/namespaces/shop/secrets/db", "shop", "db", base, changed).toString().contains(ObjectEdits.encoded("another-fake")))
  }

  @Test
  fun aBareNumberIsLeftForTheServerToRefuse() {
    val to = typed { it.replace("not-a-real-one", "0755") }
    assertEquals("493", to.getValue("stringData").jsonObject["password"].toString())
    assertFalse("password" in to.getValue("data").jsonObject)
  }

  @Test
  fun theFormShowsTheTextsAndPutsThemBack() {
    val text = GZIPInputStream(File("src/main/assets/demo/schemas/openapi/api__v1.json.gz").inputStream()).bufferedReader().use { it.readText() }
    val form = EditForm.of(ResourceTypes.forKind("Secret")!!, KindSchemas.fromOpenApi(OpenApiIndex.of(text)!!, "", "v1", "Secret")!!, open)!!
    val password = form.typed.entries.single { it.value == "not-a-real-one" }.key
    // The type of a Secret is set once.
    assertTrue(form.typed.values.none { it == "Opaque" })
    val to = SecretText.close(EditForm.edited(form, form.all, form.typed + (password to "another-fake")))
    assertEquals(JsonObject(base.getValue("data").jsonObject + ("password" to JsonPrimitive(ObjectEdits.encoded("another-fake")))), to["data"])
  }

  @Test
  fun aSecretHasNoCopyToStartFrom() {
    assertNull(createStart(ObjectKey("Secret", "shop", "db"), live))
  }
}
