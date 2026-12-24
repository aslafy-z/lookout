package casa.nerds.lookout.data

import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Namespaces
import casa.nerds.lookout.kube.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NamespaceHeldTest {
  private val shop = Json.parseToJsonElement("""{"kind":"Namespace","metadata":{"name":"shop"},"status":{"phase":"Active"}}""").jsonObject
  private val objects = listOf(IndexedObject("ConfigMap", "shop", "a"), IndexedObject("ConfigMap", "shop", "b"), IndexedObject("Secret", "other", "c"))

  private fun page(index: MetadataIndex?): KindPage = Namespaces.page(shop, emptyList(), index.heldIn("shop"), emptyList())

  private fun KindPage.count() = en().stats.single { it.label == "objects" }.value

  @Test
  fun aNamespaceSaysWhichKindsItsCountsMiss() {
    // The first index opens on the kinds that answered; a Node and a PersistentVolume are in no namespace.
    val page = page(MetadataIndex(objects, refused = listOf("Secret", "Node"), unread = listOf("Service", "Deployment", "PersistentVolume")))
    assertEquals(listOf("Not counted" to "Deployment, Service not read · Secret may not be listed"), page.en().rows)
    assertEquals("2+", page.count())
    assertEquals(listOf("ConfigMap"), page.holds.map { it.kind })
  }

  @Test
  fun aKindSaysHowManyOfItsObjectsHaveAProblem() {
    val certificates = listOf(IndexedObject("Certificate", "shop", "a", problem = "Expired"), IndexedObject("Certificate", "shop", "b"), IndexedObject("Certificate", "other", "c", problem = "Expired"))
    assertEquals(listOf("Certificate" to 1, "ConfigMap" to 0), page(MetadataIndex(certificates + objects, refused = emptyList())).holds.map { it.kind to it.failing })
  }

  @Test
  fun anIndexThatCouldNotBeReadCountsNothing() {
    assertEquals(listOf("Not counted" to "Every kind but pods not read"), page(null).en().rows)
    assertEquals("0+", page(null).count())
  }

  @Test
  fun aWholeIndexCountsAll() {
    val page = page(MetadataIndex(objects, refused = listOf("Node")))
    assertEquals(emptyList<Pair<String, String>>(), page.en().rows)
    assertEquals("2", page.count())
  }
}
