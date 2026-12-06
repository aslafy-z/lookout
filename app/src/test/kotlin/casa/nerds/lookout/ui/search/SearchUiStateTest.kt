package casa.nerds.lookout.ui.search

import casa.nerds.lookout.kube.IndexedObject
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchUiStateTest {

  private val index =
    listOf(
      IndexedObject("ConfigMap", "monitoring", "loki"),
      IndexedObject("ConfigMap", "monitoring", "alloy"),
      IndexedObject("Pod", "monitoring", "loki-0"),
      IndexedObject("Pod", "media", "jellyfin-0"),
    )

  private fun state(q: String) = searchUiState("c", index, null, q, 50, null, null, talos = false)

  @Test
  fun theKindInTheQueryNarrowsAndTheChipsStillCountEveryKind() {
    val s = state("ns:monitoring kind:cm ")
    assertEquals("ConfigMap", s.kindFilter)
    assertEquals(listOf("alloy", "loki"), s.hits.map { it.obj.name })
    assertEquals(listOf("ConfigMap" to 2, "Pod" to 1), s.kindCounts)
  }

  @Test
  fun withoutAKindNothingIsSelected() {
    val s = state("ns:monitoring")
    assertEquals(null, s.kindFilter)
    assertEquals(3, s.hits.size)
  }
}
