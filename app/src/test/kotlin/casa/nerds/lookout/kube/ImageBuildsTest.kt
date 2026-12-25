package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a workload says of the builds its pods run under one tag. */
class ImageBuildsTest {
  private val old = "sha256:" + "a".repeat(64)
  private val new = "sha256:" + "b".repeat(64)

  private fun pod(digest: String?, node: String = "n1", image: String = "web:latest", deleted: String? = null) =
    KubePod(
      metadata = PodMeta(name = "web", deletionTimestamp = deleted),
      spec = PodSpec(nodeName = node, containers = listOf(ContainerSpec("web", image))),
      status = PodStatus(phase = "Running", containerStatuses = listOf(ContainerStatus(name = "web", imageID = digest?.let { "registry.example.com/web@$it" }.orEmpty()))),
    )

  private fun node(name: String, arch: String) = KubeNode(metadata = NodeMeta(name = name, labels = mapOf("kubernetes.io/arch" to arch)))

  private fun builds(pods: List<KubePod>, vararg nodes: KubeNode) =
    ImageBuilds.told(listOf(Entry("web", image = "web:latest")), pods, nodes.toList()).single().facts.map { (label, value) -> "${label.en()}: ${value.en()}" }

  @Test
  fun aTagPushedAgainShowsItsBuilds() {
    assertEquals(listOf("Builds: 2 for one tag\naaaaaaaaaaaa · 2 pods\nbbbbbbbbbbbb · 1 pod"), builds(listOf(pod(new), pod(old), pod(old))))
    assertEquals("one build", emptyList<String>(), builds(listOf(pod(old), pod(old))))
    assertEquals("not told yet, or by its ID alone", emptyList<String>(), builds(listOf(pod(old), pod(null))))
  }

  @Test
  fun aPodThatLeavesOrOfAnotherRevisionIsNotCompared() {
    assertEquals(emptyList<String>(), builds(listOf(pod(new), pod(old, image = "web:1.4"), pod(old, deleted = "2026-12-24T20:00:00Z"))))
  }

  @Test
  fun anotherProcessorIsNotAnotherBuild() {
    val nodes = arrayOf(node("n1", "amd64"), node("n2", "arm64"), node("n3", "amd64"))
    assertEquals(emptyList<String>(), builds(listOf(pod(old, "n1"), pod(new, "n2")), *nodes))
    assertEquals(1, builds(listOf(pod(old, "n1"), pod(new, "n3")), *nodes).size)
    assertEquals(
      "the digest of the other processor is not a third build",
      listOf("Builds: 2 for one tag\naaaaaaaaaaaa · 2 pods\nbbbbbbbbbbbb · 1 pod"),
      builds(listOf(pod(old, "n1"), pod(old, "n3"), pod(new, "n3"), pod("sha256:" + "c".repeat(64), "n2")), *nodes),
    )
  }

  @Test
  fun machinesNotReadAreNotCompared() {
    assertEquals(emptyList<String>(), builds(listOf(pod(old, "n1"), pod(new, "n2"))))
    assertEquals("one of them was not", emptyList<String>(), builds(listOf(pod(old, "n1"), pod(new, "n2")), node("n1", "amd64")))
    assertEquals("a machine has one processor", 1, builds(listOf(pod(old, "n1"), pod(new, "n1"))).size)
  }
}
