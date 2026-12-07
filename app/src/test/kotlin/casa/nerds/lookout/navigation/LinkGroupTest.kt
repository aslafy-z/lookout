package casa.nerds.lookout.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkGroupTest {

  @Test
  fun theGroupIsWrittenAfterTheKindAsKubectlDoes() {
    val target = LinkTarget.Object("CephBlockPool", "rook-ceph", "safe-fast", "ceph.rook.io")
    assertEquals("lookout://object/CephBlockPool.ceph.rook.io/rook-ceph/safe-fast", Links.text(target))
    assertEquals(target, Links.parse(Links.text(target))?.target)
  }

  @Test
  fun aLinkWithTheGroupAsAQueryStillOpens() {
    assertEquals(
      LinkTarget.Object("CephBlockPool", "rook-ceph", "safe-fast", "ceph.rook.io"),
      Links.parse("lookout://object/CephBlockPool/rook-ceph/safe-fast?group=ceph.rook.io")?.target,
    )
  }

  @Test
  fun aClusterScopedKindTakesItsGroupToo() {
    val target = LinkTarget.Object("ClusterIssuer", null, "letsencrypt", "cert-manager.io")
    assertEquals("lookout://object/ClusterIssuer.cert-manager.io/letsencrypt", Links.text(target))
    assertEquals(target, Links.parse(Links.text(target))?.target)
  }
}
