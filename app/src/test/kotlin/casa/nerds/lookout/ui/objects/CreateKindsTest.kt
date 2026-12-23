package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.store.Uses
import org.junit.Assert.assertEquals
import org.junit.Test

class CreateKindsTest {
  private fun known(kind: String, vararg short: String) = ApiKind(ResourceTypes.forKind(kind)!!, kind.lowercase(), short.toList())

  private val certificate = ApiKind(ResourceType("Certificate", "cert-manager.io", "v1", "certificates", namespaced = true), "certificate", listOf("cert"))
  private val catalog =
    ApiCatalog(listOf(certificate, known("ConfigMap", "cm"), known("Deployment", "deploy"), known("Service", "svc"), known("ReplicaSet", "rs"), known("Node", "no").copy(creates = false)))

  private fun offered(near: List<String> = emptyList(), uses: Uses = Uses.NONE, query: String = "") = CreateKinds.offered(catalog, near, uses, query).map { it.kind }

  @Test
  fun theUsualKindsComeFirstAndOnlyThoseTheServerCreates() {
    assertEquals(listOf("Deployment", "Service", "ConfigMap", "Certificate", "ReplicaSet"), offered())
  }

  @Test
  fun whatWasLookedForThenWhatIsUsedComesBefore() {
    assertEquals("ConfigMap", offered(near = listOf("ConfigMap")).first())
    assertEquals("Certificate", offered(near = listOf("cert")).first())
    val hour = 3_600_000L
    val used = Uses().opened("Certificate", "shop", "web", 0).opened("Certificate", "shop", "web", hour * 2).opened("Certificate", "shop", "api", hour * 4)
    assertEquals(listOf("ConfigMap", "Certificate", "Deployment"), offered(near = listOf("cm"), uses = used).take(3))
  }

  @Test
  fun aKindIsFoundByAPartOfItsNameItsShortNameOrItsGroup() {
    assertEquals(listOf("ConfigMap"), offered(query = "cm"))
    assertEquals(listOf("ReplicaSet"), offered(query = "Set"))
    assertEquals(listOf("Certificate"), offered(query = "cert-manager"))
    assertEquals(emptyList<String>(), offered(query = "node"))
  }
}
