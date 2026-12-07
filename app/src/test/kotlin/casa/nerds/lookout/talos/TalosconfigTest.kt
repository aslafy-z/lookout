package casa.nerds.lookout.talos

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosconfigTest {

  private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

  private val cert = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"
  private val key = "-----BEGIN ED25519 PRIVATE KEY-----\nBBBB\n-----END ED25519 PRIVATE KEY-----\n"

  private val text =
    """
    context: lab
    contexts:
      lab:
        endpoints: [51.158.206.88]
        nodes: [192.168.1.145]
        ca: ${b64(cert)}
        crt: ${b64(cert)}
        key: ${b64(key)}
      bare:
        endpoints: []
        ca: ${b64(cert)}
        crt: ${b64(cert)}
        key: ${b64(key)}
    """
      .trimIndent()

  @Test
  fun resolvesAContext() {
    val ctx = Talosconfig.parse(text).resolve("lab")
    assertEquals(listOf("51.158.206.88"), ctx.endpoints)
    assertEquals(listOf("192.168.1.145"), ctx.nodes)
    assertEquals(key, ctx.keyPem)
    assertTrue("PRIVATE" !in ctx.toString())
  }

  @Test
  fun aContextWithoutEndpointsReachesTheClusterApiServerHost() {
    val bare = Talosconfig.parse(text).resolve("bare")
    assertEquals(emptyList<String>(), bare.endpoints)
    assertEquals(listOf("51.158.206.88"), bare.withEndpointFrom("https://51.158.206.88:6443").endpoints)
    assertEquals(listOf("fd00::1"), bare.withEndpointFrom("https://[fd00::1]:6443").endpoints)
    assertEquals(listOf("51.158.206.88"), Talosconfig.parse(text).resolve("lab").withEndpointFrom("https://10.0.0.1:6443").endpoints)
  }

  @Test
  fun splitsEndpoints() {
    assertEquals("51.158.206.88" to 50000, TalosClient.splitEndpoint("51.158.206.88"))
    assertEquals("127.0.0.1" to 46667, TalosClient.splitEndpoint("127.0.0.1:46667"))
    assertEquals("fd00::1" to 50000, TalosClient.splitEndpoint("[fd00::1]"))
    assertEquals("fd00::1" to 50001, TalosClient.splitEndpoint("[fd00::1]:50001"))
    assertEquals("fd00::1" to 50000, TalosClient.splitEndpoint("fd00::1"))
  }

  @Test
  fun removingOneOfTwoContextsKeepsTheOtherAsItWas() {
    val left = Talosconfig.parse(Talosconfig.parse(text).without("bare")!!)
    assertEquals(setOf("lab"), left.contexts.keys)
    assertEquals("lab", left.context)
    val lab = left.resolve("lab")
    assertEquals(listOf("51.158.206.88"), lab.endpoints)
    assertEquals(listOf("192.168.1.145"), lab.nodes)
    assertEquals(cert, lab.certificatePem)
    assertEquals(key, lab.keyPem)
  }

  @Test
  fun removingTheContextTheFileNamesDropsThatNameToo() {
    val left = Talosconfig.parse(Talosconfig.parse(text).without("lab")!!)
    assertEquals(setOf("bare"), left.contexts.keys)
    assertNull(left.context)
    assertEquals(key, left.resolve("bare").keyPem)
  }

  @Test
  fun removingTheLastContextLeavesNothingToStore() {
    val one = Talosconfig.parse(Talosconfig.parse(text).without("bare")!!)
    assertNull(one.without("lab"))
    // A name the file does not hold removes nothing.
    assertEquals(setOf("lab"), Talosconfig.parse(one.without("gone")!!).contexts.keys)
  }
}
