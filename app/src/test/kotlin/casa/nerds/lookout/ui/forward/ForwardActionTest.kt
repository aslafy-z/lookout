package casa.nerds.lookout.ui.forward

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardActionTest {

  @Test
  fun aServiceAlwaysOffersForwardPortWithItsOwnButton() {
    assertTrue(forwardable("Service", null, emptyList()))
    assertTrue(forwardable("Service", "", emptyList()))
    assertFalse(forwardInMenu("Service", null))
    assertFalse(forwardInMenu("Service", ""))
  }

  @Test
  fun forwardPortStaysInTheMenuElsewhere() {
    assertTrue(forwardInMenu("Pod", null))
    assertTrue(forwardInMenu("Deployment", "apps"))
    // A kind named Service in another group is no core Service.
    assertTrue(forwardInMenu("Service", "serving.knative.dev"))
    assertFalse(forwardable("Service", "serving.knative.dev", emptyList()))
  }
}
