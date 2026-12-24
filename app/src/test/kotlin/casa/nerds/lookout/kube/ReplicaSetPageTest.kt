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
    assertEquals(listOf("Revision" to "7"), page.rows)
    assertEquals(listOf("web"), page.entries.map { it.title })
  }
}
