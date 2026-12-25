package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The conditions of a namespace being deleted, in the words of the namespace controller of Kubernetes 1.34. */
class NamespaceHoldTest {
  private fun of(vararg conditions: Pair<String, String>, status: String = "True") =
    NamespaceHold.of(
      buildJsonObject {
        put(
          "status",
          buildJsonObject {
            put(
              "conditions",
              buildJsonArray {
                conditions.forEach { (type, message) ->
                  add(
                    buildJsonObject {
                      put("type", type)
                      put("status", status)
                      put("message", message)
                    }
                  )
                }
              },
            )
          },
        )
      }
    )

  @Test
  fun whatIsLeftIsCountedByKindAndTheFinalizersNamed() {
    val hold =
      of(
        "NamespaceContentRemaining" to "Some resources are remaining: configmaps. has 1 resource instances, ingresses.networking.k8s.io has 2 resource instances, widgets.example.com has 3 resource instances",
        "NamespaceFinalizersRemaining" to "Some content in the namespace has finalizers remaining: example.com/hold in 3 resource instances, example.com/keep in 1 resource instances",
      )
    assertEquals("Held by the finalizers example.com/hold, example.com/keep", hold.why?.en())
    assertEquals("Still in it: 3 widgets.example.com, 2 Ingress, 1 ConfigMap", hold.remains?.en())
    assertEquals(
      listOf(
        HeldKind("widgets.example.com", 3, 0, "ns:shop kind:widgets.example.com "),
        HeldKind("Ingress", 2, 1, "ns:shop kind:${Search.short("Ingress")} "),
        HeldKind("ConfigMap", 1, 0, "ns:shop kind:${Search.short("ConfigMap")} "),
      ),
      hold.held("shop", mapOf("Ingress" to 1)),
    )
  }

  @Test
  fun aLineNamesTheKindsWithTheMostObjects() {
    val hold = NamespaceHold(left = mapOf("a.example.com" to 1, "b.example.com" to 5, "c.example.com" to 4, "d.example.com" to 3, "e.example.com" to 2))
    assertEquals("Still in it: 5 b.example.com, 4 c.example.com, 3 d.example.com, +2", hold.remains?.en())
  }

  @Test
  fun anApiThatDoesNotAnswerIsNamedWithItsApiService() {
    val hold =
      of(
        "NamespaceDeletionDiscoveryFailure" to
          "Discovery failed for some groups, 2 failing: unable to retrieve the complete list of server APIs: custom.metrics.k8s.io/v1beta1: the server is currently unable to handle the request, metrics.k8s.io/v1beta1: stale GroupVersion discovery: metrics.k8s.io/v1beta1"
      )
    assertEquals("Goes once the APIs custom.metrics.k8s.io/v1beta1, metrics.k8s.io/v1beta1 answer", hold.why?.en())
    assertEquals(
      listOf(Ref("APIService", null, "v1beta1.custom.metrics.k8s.io", "apiregistration.k8s.io"), Ref("APIService", null, "v1beta1.metrics.k8s.io", "apiregistration.k8s.io")),
      hold.apis,
    )
  }

  @Test
  fun aFailureIsToldUnlessItOnlySaysThatObjectsAreLeft() {
    val left = "NamespaceContentRemaining" to "Some resources are remaining: pods. has 1 resource instances"
    val still = "unexpected items still remain in namespace: shop for gvr: /v1, Resource=pods"
    assertNull(of(left, "NamespaceDeletionContentFailure" to "Failed to delete all resource types, 1 remaining: $still").why)
    val webhook = "Internal error occurred: failed calling webhook \"guard.example.com\""
    assertEquals("$webhook, $still", of(left, "NamespaceDeletionContentFailure" to "Failed to delete all resource types, 2 remaining: $webhook, $still").why?.en())
    assertEquals("what is left is not told", still, of("NamespaceDeletionContentFailure" to "Failed to delete all resource types, 1 remaining: $still").why?.en())
  }

  @Test
  fun aSentenceOfAnotherFormIsKeptAndAConditionThatDoesNotHoldIsNot() {
    val hold = of("NamespaceContentRemaining" to "Some resources are remaining: many", "NamespaceDeletionDiscoveryFailure" to "the server is away")
    assertEquals(NamespaceHold(said = listOf("Some resources are remaining: many", "the server is away")), hold)
    assertEquals(NamespaceHold(), of("NamespaceContentRemaining" to "All content successfully removed", status = "False"))
  }
}
