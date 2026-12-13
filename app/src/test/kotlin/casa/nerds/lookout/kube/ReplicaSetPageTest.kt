package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplicaSetPageTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun replicaSet(replicas: Int, available: Int) =
    json(
      """{"metadata":{"annotations":{"deployment.kubernetes.io/revision":"7"},"ownerReferences":[{"kind":"Deployment","name":"web","controller":true}]},
      "spec":{"replicas":$replicas,"template":{"spec":{"containers":[{"name":"web","image":"nginx:1.27"}]}}},
      "status":{"replicas":$replicas,"readyReplicas":$available,"availableReplicas":$available}}"""
    )

  @Test
  fun aReplicaSetTellsWhatItHasAndNoRolloutStrategy() {
    val page = KindPages.replicaSet(replicaSet(replicas = 3, available = 3)).en()
    assertEquals(listOf(Stat("3", "available")), page.stats)
    assertEquals(listOf("Revision" to "7", "Resources per pod" to "No requests or limits"), page.rows)
    assertEquals(listOf("web"), page.entries.map { it.title })
  }

  @Test
  fun anOldReplicaSetScaledToZeroWarnsOfNothing() {
    val page = KindPages.replicaSet(replicaSet(replicas = 0, available = 0)).en()
    assertEquals(listOf(Stat("0", "available")), page.stats)
  }

  @Test
  fun fewerAvailableThanWantedIsAWarning() {
    val page = KindPages.replicaSet(replicaSet(replicas = 3, available = 1)).en()
    assertEquals(listOf(Stat("1", "available", true)), page.stats)
  }
}
