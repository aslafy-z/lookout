package casa.nerds.lookout.navigation

import casa.nerds.lookout.kube.KubeWrites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInKindTest {

  @Test
  fun aKeyWithoutAGroupOrWithTheBuiltInOneIsOfTheBuiltInKind() {
    assertEquals("Service", ObjectKey("Service", "shop", "web").builtIn)
    assertEquals("Service", ObjectKey("Service", "shop", "web", "").builtIn)
    assertEquals("StatefulSet", ObjectKey("StatefulSet", "shop", "db", "apps").builtIn)
    assertEquals("HorizontalPodAutoscaler", ObjectKey("HorizontalPodAutoscaler", "shop", "web", "autoscaling").builtIn)
  }

  @Test
  fun aCustomKindThatSharesTheNameIsNot() {
    assertNull(ObjectKey("Service", "shop", "web", "serving.knative.dev").builtIn)
    assertNull(ObjectKey("StatefulSet", "shop", "db", "apps.kruise.io").builtIn)
    assertNull(ObjectKey("Secret", "shop", "db", "example.com").builtIn)
  }

  @Test
  fun aKindNoBuiltInOneIsNamedAsIsItself() {
    assertEquals("CephCluster", ObjectKey("CephCluster", "rook-ceph", "main", "ceph.rook.io").builtIn)
  }

  @Test
  fun restartAndScaleAreOfTheBuiltInWorkloadsOnly() {
    val custom = ObjectKey("StatefulSet", "shop", "db", "apps.kruise.io")
    assertFalse(custom.builtIn in KubeWrites.RESTARTABLE)
    assertFalse(custom.builtIn in KubeWrites.SCALABLE)
    val core = ObjectKey("StatefulSet", "shop", "db", "apps")
    assertTrue(core.builtIn in KubeWrites.RESTARTABLE)
    assertTrue(core.builtIn in KubeWrites.SCALABLE)
  }
}
