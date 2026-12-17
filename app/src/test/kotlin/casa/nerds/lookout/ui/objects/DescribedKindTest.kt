package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.navigation.ExplainKey
import org.junit.Assert.assertEquals
import org.junit.Test

class DescribedKindTest {

  @Test
  fun theRootOfTheTextNamesTheKindToExplain() {
    assertEquals(ExplainKey("Pod", null, "v1"), describedKind("apiVersion: v1\nkind: Pod\nmetadata:\n  name: web\n"))
    assertEquals(ExplainKey("Deployment", "apps", "v1"), describedKind("kind: Deployment\napiVersion: apps/v1\n"))
    assertEquals(ExplainKey("Certificate", "cert-manager.io", "v1"), describedKind("apiVersion: cert-manager.io/v1\nkind: Certificate\n"))
    assertEquals(null, describedKind("kind: Pod\n"))
    assertEquals(null, describedKind("machine:\n  type: worker\n"))
  }
}
