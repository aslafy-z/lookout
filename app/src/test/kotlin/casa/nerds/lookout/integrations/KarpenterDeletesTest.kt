package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KarpenterDeletesTest {
  private val server = FakeServer()
  private val base = "/apis/karpenter.sh/v1"

  private suspend fun read(kind: String, path: String): ModuleDelete? =
    IntegrationModules.deleted(KubeClient(server.url("").toString().trimEnd('/'), server.client), kind, Karpenter.GROUP, "u1", path)

  private suspend fun pool(claims: String): ModuleDelete? {
    server.enqueue(MockResponse(body = """{"apiVersion":"karpenter.sh/v1","kind":"NodePool","metadata":{"name":"general"}}"""))
    server.enqueue(MockResponse(body = """{"items":[$claims]}"""))
    return read("NodePool", "$base/nodepools/general")
  }

  @Test
  fun aPoolTakesTheMachinesItLaunched() = runTest {
    val going = """{"metadata":{"name":"c","deletionTimestamp":"2026-12-25T01:00:00Z"},"status":{"nodeName":"ip-3"}}"""
    val module = pool("""{"metadata":{"name":"a"},"status":{"nodeName":"ip-1"}},{"metadata":{"name":"b"},"status":{"providerID":"aws:///i-2"}},{"metadata":{"name":"d"}},$going""")
    assertEquals("Karpenter also drains and stops the 2 machines it launched.", module?.warning?.en())
    assertEquals("Their pods start elsewhere where there is room, and wait where there is none.", module?.note?.en())
    assertTrue(module?.typed == true)
    assertEquals("$base/nodepools/general", server.takeRequest().target)
    assertEquals("$base/nodeclaims?labelSelector=karpenter.sh%2Fnodepool%3Dgeneral", server.takeRequest().target)
  }

  @Test
  fun aPoolWithoutAMachineGoesAsAnyObject() = runTest { assertEquals(ModuleDelete(), pool("""{"metadata":{"name":"a"}}""")) }

  @Test
  fun aClaimTakesItsMachine() = runTest {
    server.enqueue(MockResponse(body = """{"apiVersion":"karpenter.sh/v1","kind":"NodeClaim","metadata":{"name":"general-x7k2p"},"status":{"nodeName":"ip-1","providerID":"aws:///i-1"}}"""))
    val module = read("NodeClaim", "$base/nodeclaims/general-x7k2p")
    assertEquals("Karpenter also drains and stops its machine, ip-1.", module?.warning?.en())
    assertFalse(module?.typed == true)
  }

  @Test
  fun theNameOfAPoolIsTypedUntilItsMachinesAreRead() {
    val unread = IntegrationModules.deletes("NodePool", Karpenter.GROUP)
    assertTrue(unread?.typed == true)
    assertEquals("Karpenter also drains and stops the machines it launched.", unread?.warning?.en())
    assertNull("an event names no group", IntegrationModules.deletes("NodePool", null)?.warning)
    assertNull(IntegrationModules.deletes("NodePool", "example.com"))
  }
}
