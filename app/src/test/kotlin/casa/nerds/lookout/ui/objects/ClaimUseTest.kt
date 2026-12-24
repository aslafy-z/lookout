package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.ClaimFill
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

class ClaimUseTest {
  private fun fill(node: String, pod: String, store: String?) = ClaimFill("shop", "data", 1, 2, null, null, node, pod, listOfNotNull(pod.ifEmpty { null }), shared = false, store = store)

  @Test
  fun aFillSaysWhereItWasMeasured() {
    assertEquals("Measured on n1, through pod db-0", measuredBy(fill("n1", "db-0", null)).en())
    assertEquals("Measured by the kubelet, read from Prometheus", measuredBy(fill("n1", "", "Prometheus")).en())
  }
}
