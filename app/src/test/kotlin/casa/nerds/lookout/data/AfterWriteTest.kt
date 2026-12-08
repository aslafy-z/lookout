package casa.nerds.lookout.data

import casa.nerds.lookout.data.AfterWrite.Shared
import casa.nerds.lookout.kube.WriteAction
import org.junit.Assert.assertEquals
import org.junit.Test

class AfterWriteTest {
  @Test
  fun whatIsDoneToANodeMakesTheNodeListStale() {
    assertEquals(setOf(Shared.NODES), AfterWrite.of(WriteAction.Cordon("worker-1", cordon = true)))
    assertEquals(setOf(Shared.NODES, Shared.PODS), AfterWrite.of(WriteAction.Delete("/api/v1/nodes/worker-1", "Node", null, "", "worker-1", "uid")))
  }

  @Test
  fun whatTakesAPodAwayMakesThePodListStale() {
    assertEquals(setOf(Shared.PODS), AfterWrite.of(WriteAction.Evict("media", "web-1", "uid")))
    assertEquals(setOf(Shared.PODS), AfterWrite.of(WriteAction.Delete("/api/v1/namespaces/media/pods/web-1", "Pod", "", "media", "web-1", "uid")))
    assertEquals(setOf(Shared.PODS), AfterWrite.of(WriteAction.DeleteNodeShell("kube-system", "lookout-shell-1")))
  }

  @Test
  fun anythingElseLeavesTheSharedListsAlone() {
    assertEquals(emptySet<Shared>(), AfterWrite.of(WriteAction.Restart("Deployment", "media", "web")))
    assertEquals(emptySet<Shared>(), AfterWrite.of(WriteAction.Delete("/apis/apps/v1/namespaces/media/deployments/web", "Deployment", "apps", "media", "web", "uid")))
    // A Pod of another group is not the core Pod.
    assertEquals(emptySet<Shared>(), AfterWrite.of(WriteAction.Delete("/apis/example.com/v1/namespaces/media/pods/web", "Pod", "example.com", "media", "web", "uid")))
  }
}
