package casa.nerds.lookout.talos

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosconfigTest {

  private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

  private val text =
    """
    context: lab
    contexts:
      lab:
        endpoints: [51.158.206.88]
        nodes: [192.168.1.145]
        ca: ${b64("CA")}
        crt: ${b64("CRT")}
        key: ${b64("KEY")}
      empty:
        endpoints: []
    """
      .trimIndent()

  @Test
  fun resolvesAContext() {
    val ctx = Talosconfig.parse(text).resolve("lab")
    assertEquals(listOf("51.158.206.88"), ctx.endpoints)
    assertEquals(listOf("192.168.1.145"), ctx.nodes)
    assertEquals("KEY", ctx.keyPem)
    assertTrue("KEY" !in ctx.toString())
  }

  @Test
  fun refusesAContextWithoutEndpoints() {
    val error = runCatching { Talosconfig.parse(text).resolve("empty") }.exceptionOrNull()
    assertTrue(error is TalosconfigException)
  }

  @Test
  fun splitsEndpoints() {
    assertEquals("51.158.206.88" to 50000, TalosClient.splitEndpoint("51.158.206.88"))
    assertEquals("127.0.0.1" to 46667, TalosClient.splitEndpoint("127.0.0.1:46667"))
    assertEquals("fd00::1" to 50000, TalosClient.splitEndpoint("[fd00::1]"))
    assertEquals("fd00::1" to 50001, TalosClient.splitEndpoint("[fd00::1]:50001"))
    assertEquals("fd00::1" to 50000, TalosClient.splitEndpoint("fd00::1"))
  }
}
