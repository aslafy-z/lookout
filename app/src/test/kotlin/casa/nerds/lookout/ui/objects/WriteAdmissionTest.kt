package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.AdmissionTarget
import casa.nerds.lookout.kube.WriteAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WriteAdmissionTest {
  private val web = AdmissionTarget("apps", "v1", "deployments", true, "shop", "web")

  @Test
  fun beforeItsCheckAnActionNamesItsWriteOnThePagesObject() {
    assertEquals(AdmissionOp("UPDATE", "scale"), opBefore(WriteAction.Scale("Deployment", "shop", "web", 2, 3), web))
    assertEquals(AdmissionOp("UPDATE"), opBefore(WriteAction.Restart("Deployment", "shop", "web"), web))
    assertEquals(AdmissionOp("DELETE"), opBefore(WriteAction.Delete("/apis/apps/v1/namespaces/shop/deployments/web", "Deployment", "apps", "shop", "web", null), web))
    // A write on another object, or on another page's object: nothing the page's checks tell.
    assertNull(opBefore(WriteAction.RunCronJob("shop", "web", "web-manual-1"), web))
    assertNull(opBefore(WriteAction.Restart("Deployment", "shop", "api"), web))
  }

  @Test
  fun aRestartAScaleUpOrARollbackMakesPods() {
    assertTrue(makesPods(WriteAction.Restart("Deployment", "shop", "web")))
    assertTrue(makesPods(WriteAction.Scale("Deployment", "shop", "web", 2, 3)))
    assertFalse(makesPods(WriteAction.Scale("Deployment", "shop", "web", 3, 2)))
    assertTrue(makesPods(WriteAction.RolloutPause("shop", "web", pause = false)))
    assertFalse(makesPods(WriteAction.RolloutPause("shop", "web", pause = true)))
  }
}
