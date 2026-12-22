package casa.nerds.lookout.store

import casa.nerds.lookout.kube.SchemaSkeleton
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftStoreTest {
  @get:Rule val folder = TemporaryFolder()

  /** Stands for the Keystore: what is on disk is not the text. */
  private val box =
    object : SecretBox {
      override fun seal(plain: ByteArray) = plain.reversedArray()

      override fun open(box: ByteArray) = box.reversedArray()
    }
  private var late = 0L
  private val dir by lazy { File(folder.root, "drafts") }
  private val store by lazy { DraftStore(dir, box) { System.currentTimeMillis() + late } }
  private val id = DraftId("file/prod", "/api/v1/namespaces/web/configmaps/a")
  private val draft = KeptDraft("a: 2", "a: 1", buildJsonObject { put("a", 1) }, mapOf("image:" to SchemaSkeleton.Hint("image", "<image>")))

  private fun keep(id: DraftId) = store.write(id, store.seal(draft))

  @Test
  fun aTextComesBackAsItWasTyped() {
    assertNull(store.read(id))
    keep(id)
    assertTrue(store.has(id))
    assertEquals(draft, store.read(id)?.first)
    // Another process reads it too, and nothing of it is in clear.
    assertEquals(draft, DraftStore(dir, box).read(id)?.first)
    assertFalse("a: 2" in dir.listFiles()!!.single().readText())
    store.drop(id)
    assertFalse(store.has(id))
    assertEquals(0, dir.listFiles()!!.size)
  }

  @Test
  fun aTextIsLeftBehindAfterADay() {
    keep(id)
    late = DraftStore.KEEP_MS - 60_000
    store.prune()
    assertTrue(store.has(id))
    late = DraftStore.KEEP_MS + 60_000
    assertFalse(store.has(id))
    assertNull(store.read(id))
    store.prune()
    assertEquals(0, dir.listFiles()!!.size)
  }

  @Test
  fun aRemovedClusterTakesItsTextsWithIt() {
    val other = id.copy(cluster = "file/staging")
    keep(id)
    keep(id.copy(about = "create"))
    keep(other)
    store.forget(listOf("file/prod"))
    assertFalse(store.has(id))
    assertTrue(store.has(other))
    assertEquals(1, dir.listFiles()!!.size)
  }

  @Test
  fun aFileThatDoesNotReadIsNone() {
    store.write(id, "not a draft".toByteArray())
    assertNull(store.read(id))
    assertEquals(JsonObject(emptyMap()), KeptDraft("", "", JsonObject(emptyMap())).base)
  }
}
