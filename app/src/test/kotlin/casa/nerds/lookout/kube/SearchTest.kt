package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {

  private val index =
    listOf(
      IndexedObject("Deployment", "media", "jellyfin", mapOf("app" to "jellyfin")),
      IndexedObject("Pod", "media", "jellyfin-6d9f-tq2", mapOf("app" to "jellyfin")),
      IndexedObject("Service", "media", "jellyfin"),
      IndexedObject("Deployment", "media", "jellyseerr"),
      IndexedObject("Secret", "media", "jellyfin-api-key"),
      IndexedObject("Deployment", "staging", "jellyfin"),
      IndexedObject("Node", null, "jupiter"),
    )

  @Test
  fun parsesFilters() {
    assertEquals(SearchQuery("jelly", "media", "Deployment", mapOf("app" to "x")), Search.parse("ns:media deploy/jelly app=x"))
  }

  @Test
  fun understandsAPastedKubectlLine() {
    val q = Search.parse("kubectl -n media logs pod/immich-ml-7f9c -f")
    assertEquals(SearchQuery("immich-ml-7f9c", "media", "Pod", emptyMap()), q)
  }

  @Test
  fun workloadsRankAboveTheirPodsAndServices() {
    val hits = Search.search(index, Search.parse("jellyfin"))
    assertEquals("Deployment", hits.first().obj.kind)
    assertTrue(hits.take(3).all { it.obj.name == "jellyfin" })
  }

  @Test
  fun namespaceFilterNarrows() {
    val hits = Search.search(index, Search.parse("ns:staging jelly"))
    assertEquals(listOf("staging"), hits.map { it.obj.namespace }.distinct())
  }

  @Test
  fun lettersInOrderStillMatch() {
    assertEquals("jellyseerr", Search.search(index, Search.parse("jlsr")).single().obj.name)
  }

  @Test
  fun substringMatchesHideLetterOnlyMatches() {
    val extra = listOf(IndexedObject("Node", null, "lookout-control-plane"), IndexedObject("Deployment", "kube-system", "coredns"))
    assertEquals(listOf("coredns"), Search.search(index + extra, Search.parse("core")).map { it.obj.name })
  }

  @Test
  fun marksTheMatchedRange() {
    val hit = Search.search(index, Search.parse("seerr")).single()
    assertEquals(5 until 10, hit.matched)
  }
}
