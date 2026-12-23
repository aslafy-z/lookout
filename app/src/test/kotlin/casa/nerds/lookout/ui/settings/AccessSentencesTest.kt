package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.Listed
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessSentencesTest {
  private fun told(everyNamespace: Boolean, namespaces: List<String> = emptyList(), nodes: Boolean = true, refused: Set<Listed> = emptySet(), admission: Boolean = false) =
    accessSentences(AccessView(everyNamespace, namespaces, nodes, refused), admission)

  @Test
  fun aClusterReadByNamespaceSaysItOnce() {
    val refused = setOf(Listed.PODS, Listed.NODES)
    assertEquals(listOf(R.string.access_limited_namespaces, R.string.access_no_nodes), told(false, listOf("web"), nodes = false, refused = refused))
    assertEquals(listOf(R.string.access_limited_no_namespace), told(false, refused = setOf(Listed.PODS)))
  }

  @Test
  fun aRefusedListIsSaidOnlyWhenTheRestIsRead() {
    assertEquals("nodes have their own sentence", listOf(R.string.access_limited_no_nodes), told(true, nodes = false, refused = setOf(Listed.NODES)))
    assertEquals(listOf(R.string.access_limited_lists, R.string.access_refused_admission), told(true, refused = setOf(Listed("batch", "jobs")), admission = true))
  }
}
