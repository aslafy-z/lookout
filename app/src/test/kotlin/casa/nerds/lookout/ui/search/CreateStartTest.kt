package casa.nerds.lookout.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CreateStartTest {

  @Test
  fun aListOfOneKindOrOneNamespaceCreatesThere() {
    val pods = createStart("kind:pod ")
    assertEquals("Pod" to null, pods?.kind to pods?.namespace)
    val both = createStart("kind:deploy ns:shop ")
    assertEquals("Deployment" to "shop", both?.kind to both?.namespace)
    val shop = createStart("ns:shop ")
    assertEquals(null to "shop", shop?.kind to shop?.namespace)
  }

  @Test
  fun theBrowsePageCreatesFromNothing() {
    val start = createStart("")
    assertEquals(null to null, start?.kind to start?.namespace)
  }

  @Test
  fun aSearchByNameAsksForTheKindTheOneLookedForFirst() {
    val named = createStart("kind:cm app", listOf("ConfigMap"))
    assertEquals(listOf("ConfigMap"), named?.near)
    assertNull(named?.kind)
    val found = createStart("ns:shop app", listOf("Deployment", "Service", "Pod", "Secret"))
    assertEquals("shop" to listOf("Deployment", "Service", "Pod"), found?.namespace to found?.near)
    assertEquals(emptyList<String>(), createStart("nothing-like-it")?.near)
  }

  @Test
  fun aListOfWhatIsFilteredOffersNoCreation() {
    for (query in listOf("kind:pod is:failing", "kind:pod on:worker-1", "ns:shop app=web", "kind:pod of:deploy/web", "ns:shop uses:cm/web", "talos:links")) assertNull(query, createStart(query))
  }
}
