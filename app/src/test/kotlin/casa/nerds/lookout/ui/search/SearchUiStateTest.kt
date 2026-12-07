package casa.nerds.lookout.ui.search

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.ResourceType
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

  @Test
  fun aWordThatNamesACustomKindListsItsObjectsBeforeTheNameMatches() {
    val kind = ApiKind(ResourceType("CephCluster", "ceph.rook.io", "v1", "cephclusters", namespaced = true), "cephcluster", emptyList())
    val cat = ApiCatalog(listOf(kind))
    val objects = listOf(IndexedObject("CephCluster", "rook-ceph", "rook-ceph", group = "ceph.rook.io"))
    val idx = index + IndexedObject("ConfigMap", "rook-ceph", "grafana-dashboard-cephcluster")
    val s = searchUiState("c", idx, null, "cephcluster", 50, cat, CustomList(kind, objects, null), talos = false)
    assertEquals(listOf("rook-ceph", "grafana-dashboard-cephcluster"), s.hits.map { it.obj.name })
    assertEquals(null, s.kindFilter)
    assertEquals(null, searchUiState("c", idx, null, "cephcluster", 50, cat, CustomList(kind, null, "forbidden"), talos = false).problem)
  }
}
