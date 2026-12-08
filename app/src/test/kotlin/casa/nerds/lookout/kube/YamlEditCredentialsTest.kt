package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edit YAML of a VMUser: its inline password and token, and their copy in the last-applied annotation, never show. */
class YamlEditCredentialsTest {

  private val user: JsonObject = Json.parseToJsonElement(javaClass.getResource("/monitoring/vmuser-ingest.json")!!.readText()).jsonObject

  private val base = YamlEdit.clean(user)

  private fun ok(text: String): JsonObject = (YamlEdit.read(text, base) as YamlRead.Ok).obj

  @Test
  fun theEditorTextHidesTheCredentials() {
    val text = YamlEdit.write(base)
    assertFalse(text.contains("not-a-real"))
    assertTrue(Regex("bearerToken: \"?<hidden>\"?").containsMatchIn(text))
  }

  @Test
  fun aTextLeftAsItIsReadsBackAsTheObject() {
    assertEquals(base, ok(YamlEdit.write(base)))
  }

  @Test
  fun anotherFieldChangedKeepsTheCredentials() {
    val edited = ok(YamlEdit.write(base).replace("/api/v1/write", "/api/v1/import"))
    assertEquals(base["spec"]!!.jsonObject["bearerToken"], edited["spec"]!!.jsonObject["bearerToken"])
    val patch = ObjectEdits.change(user, edited)
    assertFalse(patch.body.contains("bearerToken"))
    assertFalse(patch.shown.contains("not-a-real"))
  }

  @Test
  fun aNewTokenIsSentButNeverShown() {
    val text = Regex("bearerToken: \"?<hidden>\"?").replace(YamlEdit.write(base), "bearerToken: another-fake-token")
    val edited = ok(text)
    val patch = ObjectEdits.change(user, edited)
    assertTrue(patch.body.contains("another-fake-token"))
    assertFalse(patch.shown.contains("another-fake-token"))
    val diff = YamlEdit.diff(user, edited).joinToString("\n") { it.toString() }
    assertFalse(diff.contains("another-fake-token"))
    assertFalse(diff.contains("not-a-real"))
    assertTrue(diff.contains("<hidden, new value>"))
  }
}
