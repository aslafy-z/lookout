package casa.nerds.lookout.ui.objects

import androidx.compose.ui.text.input.TextFieldValue
import casa.nerds.lookout.store.DraftId
import casa.nerds.lookout.store.DraftStore
import casa.nerds.lookout.store.SecretBox
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class YamlDraftsTest {
  @get:Rule val folder = TemporaryFolder()

  private val clear =
    object : SecretBox {
      override fun seal(plain: ByteArray) = plain

      override fun open(box: ByteArray) = box
    }
  private val id = DraftId("c", "/api/v1/namespaces/web/configmaps/a")
  private val live = buildJsonObject { put("kind", "ConfigMap") }

  @Before
  fun store() {
    YamlDrafts.store = DraftStore(folder.root, clear)
  }

  @After
  fun none() {
    YamlDrafts.drop(id)
    YamlDrafts.store = null
  }

  /** The process ends: what memory held is gone, the disk stays. */
  private fun restart() = YamlDrafts.clearMemory()

  private fun type(text: String): YamlDraft = YamlDrafts.of(id, live).also {
    it.type(TextFieldValue(text))
    YamlDrafts.keep(id, it, it.kept())
  }

  @Test
  fun aTypedTextOutlivesTheProcess() {
    type("kind: ConfigMap\ndata: {}\n")
    restart()
    assertTrue(YamlDrafts.has(id))
    val back = YamlDrafts.of(id, live)
    assertEquals("kind: ConfigMap\ndata: {}\n", back.value.text)
    // It is still an unsent text: closing asks first, and the editor says when it was typed.
    assertFalse(back.untouched)
    assertTrue(back.reopenedAt != null)
    back.type(TextFieldValue("kind: ConfigMap\n# more\n"))
    assertNull(back.reopenedAt)
  }

  @Test
  fun aTextKeptIsReadWithoutOpeningIt() {
    assertNull(YamlDrafts.typed(id))
    type("kind: ConfigMap\ndata: {}\n")
    assertEquals("kind: ConfigMap\ndata: {}\n", YamlDrafts.typed(id))
    restart()
    assertEquals("kind: ConfigMap\ndata: {}\n", YamlDrafts.typed(id))
    YamlDrafts.drop(id)
    YamlDrafts.of(id, live)
    assertNull("opened and nothing typed", YamlDrafts.typed(id))
  }

  @Test
  fun aTextSentOrGivenUpIsGone() {
    val draft = type("kind: ConfigMap\ndata: {}\n")
    val late = draft.kept()
    YamlDrafts.drop(id)
    // A write on its way when the editor closed puts nothing back.
    YamlDrafts.keep(id, draft, late)
    restart()
    assertFalse(YamlDrafts.has(id))
  }

  @Test
  fun aTextTakenBackToWhereItStartedIsNotKept() {
    val draft = type("kind: ConfigMap\ndata: {}\n")
    draft.rebase(live, keepText = false)
    YamlDrafts.keep(id, draft, draft.kept())
    restart()
    assertFalse(YamlDrafts.has(id))
  }

  @Test
  fun aTextKeptOverANewerObjectRemembersTheOneItWasWrittenFrom() {
    val draft = type("kind: ConfigMap\ndata: {}\n")
    val newer = JsonObject(live + ("kept" to JsonPrimitive(true)))
    draft.rebase(newer, keepText = true)
    assertEquals(listOf(newer, live), listOf(draft.base, draft.written))
    draft.rebase(newer, keepText = false)
    assertEquals(newer, draft.written)
  }

  @Test
  fun aTextThatMayHoldACredentialStaysInMemory() {
    type("kind: ConfigMap\ndata: {}\n")
    // The person goes on to write a Secret in the same text.
    type("kind: ConfigMap\n---\nkind: Secret\nstringData: {a: b}\n")
    assertTrue(YamlDrafts.has(id))
    restart()
    assertFalse(YamlDrafts.has(id))
  }

  @Test
  fun aTextWithTheLoginOfAnAddressStaysInMemory() {
    type("kind: ConfigMap\ndata: {database: 'postgres://db/web'}\n")
    restart()
    assertTrue("an address without a login", YamlDrafts.has(id))
    type("kind: ConfigMap\ndata: {database: 'postgres://web:not-a-real-one@db/web'}\n")
    restart()
    assertFalse("a login typed", YamlDrafts.has(id))
  }

  @Test
  fun aTextWrittenFromAnObjectWithALoginStaysInMemory() {
    val base = buildJsonObject {
      put("kind", "ConfigMap")
      put("data", buildJsonObject { put("database", "postgres://web:not-a-real-one@db/web") })
    }
    val draft = YamlDrafts.of(id, base)
    draft.type(TextFieldValue(draft.value.text + "# a note\n"))
    assertFalse(draft.value.text, "not-a-real" in draft.value.text)
    YamlDrafts.keep(id, draft, draft.kept())
    assertTrue(YamlDrafts.has(id))
    restart()
    assertFalse(YamlDrafts.has(id))
  }
}
