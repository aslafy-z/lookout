package casa.nerds.lookout.intake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HandedOverTest {
  private val send = "android.intent.action.SEND"
  private val view = "android.intent.action.VIEW"

  @Test
  fun sharedTextIsTaken() {
    assertEquals(HandedOver.Text("kind: Config\n"), HandedOver.of(send, text = "kind: Config\n", stream = null, data = null))
  }

  @Test
  fun aSharedFileIsReadFromItsProvider() {
    assertEquals(HandedOver.File("content://files/1"), HandedOver.of(send, text = null, stream = "content://files/1", data = null))
    // Some apps send the name of the file as text next to it: the file is what was shared.
    assertEquals(HandedOver.File("content://files/1"), HandedOver.of(send, text = "config.yaml", stream = "content://files/1", data = null))
    assertEquals(HandedOver.File("content://files/1"), HandedOver.of(send, text = " ", stream = "content://files/1", data = null))
  }

  @Test
  fun aFileOpenedWithLookoutIsReadFromItsProvider() {
    assertEquals(HandedOver.File("content://files/1"), HandedOver.of(view, text = null, stream = null, data = "content://files/1"))
    assertEquals(HandedOver.File("CONTENT://files/1"), HandedOver.of(view, text = null, stream = null, data = "CONTENT://files/1"))
  }

  @Test
  fun onlyAProviderIsReadNeverAPathOrAnAddress() {
    // A path would be read with the rights of Lookout itself, its own files included.
    for (uri in listOf("file:///data/data/casa.nerds.lookout/files/x.enc", "/sdcard/config", "https://example.com/config", "lookout://now", "")) {
      assertEquals(uri, HandedOver.Nothing, HandedOver.of(view, text = null, stream = null, data = uri))
      assertEquals(uri, HandedOver.Nothing, HandedOver.of(send, text = null, stream = uri, data = null))
    }
  }

  @Test
  fun anythingElseIsNothing() {
    assertEquals(HandedOver.Nothing, HandedOver.of(send, text = null, stream = null, data = null))
    assertEquals(HandedOver.Nothing, HandedOver.of(send, text = "", stream = null, data = null))
    assertEquals(HandedOver.Nothing, HandedOver.of(null, text = "kind: Config", stream = "content://files/1", data = "content://files/1"))
    assertEquals(HandedOver.Nothing, HandedOver.of("android.intent.action.MAIN", text = "kind: Config", stream = null, data = "content://files/1"))
    // What is opened is the data of the intent, what is shared its extras: neither reads the other's.
    assertEquals(HandedOver.Nothing, HandedOver.of(view, text = "kind: Config", stream = "content://files/1", data = null))
    assertEquals(HandedOver.Nothing, HandedOver.of(send, text = null, stream = null, data = "content://files/1"))
  }

  @Test
  fun sharedTextIsNeverPrinted() {
    assertFalse("s3cr3t" in HandedOver.of(send, text = "token: s3cr3t", stream = null, data = null).toString())
  }
}
