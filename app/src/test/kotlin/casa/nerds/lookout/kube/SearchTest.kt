package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
  fun aKindChipWritesItsKindIntoTheQuery() {
    assertEquals("ns:monitoring kind:cm ", Search.withKind("ns:monitoring", "ConfigMap"))
    assertEquals("ns:monitoring jelly kind:deploy ", Search.withKind("ns:monitoring kind:cm jelly ", "Deployment"))
    assertEquals("kind:PersistentVolume ", Search.withKind("", "PersistentVolume"))
    assertEquals("ns:monitoring ", Search.withKind("ns:monitoring kind:cm", null))
    assertEquals("", Search.withKind("kind:cm ", null))
  }

  @Test
  fun everyWordOfASearchMatchesTheNameOrTheNamespace() {
    val ceph =
      listOf(
        IndexedObject("Namespace", null, "rook-ceph"),
        IndexedObject("Deployment", "rook-ceph", "rook-ceph-operator"),
        IndexedObject("Deployment", "rook-ceph", "csi-rbdplugin-provisioner"),
        IndexedObject("ConfigMap", "monitoring", "grafana-dashboard-ceph-cluster"),
      )
    assertEquals(listOf("rook-ceph", "rook-ceph-operator", "csi-rbdplugin-provisioner"), Search.search(ceph, Search.parse("rook ceph")).map { it.obj.name })
    assertEquals(listOf("csi-rbdplugin-provisioner"), Search.search(ceph, Search.parse("ceph rbd")).map { it.obj.name })
  }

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

  private val pods =
    listOf(
      IndexedObject("Pod", "media", "jellyfin-1", node = "jupiter"),
      IndexedObject("Pod", "media", "immich-ml-2", node = "saturn", problem = "CrashLoopBackOff"),
      IndexedObject("Pod", "db", "pg-0", node = "jupiter", problem = "Unschedulable"),
      IndexedObject("Deployment", "media", "immich-ml", problem = "1 pod CrashLoopBackOff"),
    )

  @Test
  fun onKeepsPodsOfThatMachine() {
    assertEquals(listOf("pg-0", "jellyfin-1"), Search.search(pods, Search.parse("on:jupiter")).map { it.obj.name }.sortedDescending())
  }

  @Test
  fun isFailingListsEverythingFailingAndCombines() {
    assertEquals(3, Search.search(pods, Search.parse("is:failing")).size)
    assertEquals(listOf("pg-0"), Search.search(pods, Search.parse("is:failing on:jupiter")).map { it.obj.name })
    assertEquals(listOf("immich-ml"), Search.search(pods, Search.parse("is:failing deploy/")).map { it.obj.name })
  }

  @Test
  fun completesTheLastNamespaceOrMachineWord() {
    assertEquals("on:" to "jup", Search.completing("is:failing on:jup"))
    assertEquals("ns:" to "", Search.completing("ns:"))
    assertEquals(null, Search.completing("ns:media "))
    assertEquals("is:failing on:jupiter ", Search.complete("is:failing on:jup", "on:jupiter"))
    assertEquals("ns:media ", Search.complete("ns:me", "ns:media"))
  }

  @Test
  fun completesKindsByTheirShortName() {
    assertEquals("kind:" to "de", Search.completing("kind:de"))
    assertEquals("deploy", Search.short("Deployment"))
    assertEquals("pod", Search.short("Pod"))
    assertEquals("Deployment", Search.parse("kind:deploy ").kind)
  }

  @Test
  fun aKindAloneListsEverythingByNamespaceThenName() {
    val hits = Search.search(index, Search.parse("kind:deploy "))
    assertEquals(listOf("media/jellyfin", "media/jellyseerr", "staging/jellyfin"), hits.map { "${it.obj.namespace}/${it.obj.name}" })
  }

  @Test
  fun anAddressFindsItsPodOrMachine() {
    val objects =
      listOf(
        IndexedObject("Pod", "media", "jellyfin-1", addresses = listOf("10.244.3.17")),
        IndexedObject("Node", null, "jupiter", addresses = listOf("192.168.1.145", "fd00::5")),
        IndexedObject("Deployment", "media", "plex"),
      )
    val pod = Search.search(objects, Search.parse("10.244.3.17")).single()
    assertEquals("jellyfin-1", pod.obj.name)
    assertEquals("10.244.3.17", pod.via)
    val node = Search.search(objects, Search.parse("192.168.1")).single()
    assertEquals("jupiter", node.obj.name)
    assertEquals("192.168.1.145", node.via)
  }

  @Test
  fun readsTheTalosToken() {
    assertEquals(null, Search.parse("members").talos)
    assertEquals("", Search.parse("talos:").talos)
    val q = Search.parse("talos:links eth0")
    assertEquals("links", q.talos)
    assertEquals("eth0", q.text)
    assertFalse(q.isEmpty)
    assertEquals("talos:" to "li", Search.completing("talos:li"))
  }
}
