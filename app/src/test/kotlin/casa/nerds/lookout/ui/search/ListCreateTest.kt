package casa.nerds.lookout.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListCreateTest {

  @Test
  fun aListOfOneKindOrOneNamespaceStartsThere() {
    assertEquals("ConfigMap" to null, listCreate("kind:cm ")?.let { it.kind to it.namespace })
    assertEquals(null to "media", listCreate("ns:media ")?.let { it.kind to it.namespace })
    assertEquals("Deployment" to "media", listCreate("kind:deploy ns:media")?.let { it.kind to it.namespace })
    assertEquals("cephcluster" to null, listCreate("kind:cephcluster")?.let { it.kind to it.namespace })
  }

  @Test
  fun eachListKeepsItsOwnText() {
    assertNotEquals(listCreate("kind:cm")?.id, listCreate("kind:cm ns:media")?.id)
    assertNotEquals(listCreate("ns:home")?.id, listCreate("ns:media")?.id)
  }

  @Test
  fun aSearchOffersNothing() {
    assertNull(listCreate(""))
    assertNull(listCreate("kind:"))
    assertNull(listCreate("jellyfin"))
    assertNull(listCreate("kind:pod jelly"))
    assertNull(listCreate("kind:pod is:failing"))
    assertNull(listCreate("kind:pod on:worker-1"))
    assertNull(listCreate("ns:media app=jellyfin"))
    assertNull(listCreate("kind:pod of:deploy/web ns:media"))
    assertNull(listCreate("kind:pod uses:cm/web-config"))
    assertNull(listCreate("talos:links"))
  }
}
