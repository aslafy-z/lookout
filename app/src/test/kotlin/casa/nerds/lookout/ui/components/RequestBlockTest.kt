package casa.nerds.lookout.ui.components

import casa.nerds.lookout.kube.Sent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestBlockTest {
  @Test
  fun aShortBodyStaysInView() {
    assertFalse(foldsBody("""{"metadata":{"resourceVersion":"812734"},"spec":{"replicas":3}}"""))
    assertTrue(foldsBody("""{"kind":"DeleteOptions","apiVersion":"v1","propagationPolicy":"Background","preconditions":{"uid":"0b1c2d3e-4f50-6172-8394-a5b6c7d8e9f0"}}"""))
  }

  @Test
  fun theCopyHoldsEachRequestWithItsBody() {
    val pause = Sent("PATCH", "/apis/apps/v1/namespaces/shop/deployments/web", """{"spec":{"paused":false}}""")
    assertEquals(
      "PATCH /apis/apps/v1/namespaces/shop/deployments/web\n{\"spec\":{\"paused\":false}}\nDELETE /api/v1/namespaces/shop/pods/web-0",
      requestText(listOf(pause, Sent("DELETE", "/api/v1/namespaces/shop/pods/web-0", null))),
    )
  }
}
