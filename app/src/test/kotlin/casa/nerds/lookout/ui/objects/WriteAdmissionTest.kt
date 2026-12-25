package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.integrations.ArgoWrites
import casa.nerds.lookout.integrations.CertManagerWrites
import casa.nerds.lookout.integrations.ExternalSecretsWrites
import casa.nerds.lookout.integrations.VeleroWrites
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.AdmissionTarget
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.WriteAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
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
    // The autoscaler of the same name is another object; a renewal writes the status.
    assertNull(opBefore(WriteAction.AutoscalerRange("shop", "web", 1, 3, 2, 4), web))
    val cert = AdmissionTarget("cert-manager.io", "v1", "certificates", true, "shop", "web")
    assertEquals(AdmissionOp("UPDATE", "status"), opBefore(CertManagerWrites.Renew("/apis/cert-manager.io/v1/namespaces/shop/certificates/web", "shop", "web"), cert))
    val external = AdmissionTarget("external-secrets.io", "v1", "externalsecrets", true, "shop", "web")
    assertEquals(AdmissionOp("UPDATE"), opBefore(ExternalSecretsWrites.Refresh("/apis/external-secrets.io/v1/namespaces/shop/externalsecrets/web", "shop", "web"), external))
    // A rollback writes the app itself; a restore makes another object.
    val app = AdmissionTarget("argoproj.io", "v1alpha1", "applications", true, "argocd", "shop")
    assertEquals(AdmissionOp("UPDATE"), opBefore(ArgoWrites.Rollback("argocd", "shop", 7, "aaaaaaa"), app))
    assertNull(opBefore(VeleroWrites.Restore("shop", "web", "web-1"), web))
  }

  @Test
  fun aRestartAScaleUpOrARollbackMakesPods() {
    assertTrue(makesPods(WriteAction.Restart("Deployment", "shop", "web")))
    assertTrue(makesPods(WriteAction.Scale("Deployment", "shop", "web", 2, 3)))
    assertFalse(makesPods(WriteAction.Scale("Deployment", "shop", "web", 3, 2)))
    assertTrue(makesPods(WriteAction.RolloutPause("shop", "web", pause = false)))
    assertFalse(makesPods(WriteAction.RolloutPause("shop", "web", pause = true)))
    assertTrue(makesPods(WriteAction.RunCronJob("shop", "sweep", "sweep-manual-1")))
    assertTrue(makesPods(WriteAction.CronSuspend("shop", "sweep", suspend = false)))
    assertFalse(makesPods(WriteAction.CronSuspend("shop", "sweep", suspend = true)))
  }

  @Test
  fun aYamlEditMakesPodsWhenItRaisesTheReplicasOrChangesTheTemplate() {
    fun deployment(replicas: Int, image: String) = Json.parseToJsonElement("""{"spec": {"replicas": $replicas, "template": {"spec": {"containers": [{"name": "web", "image": "$image"}]}}}}""").jsonObject
    fun edit(from: JsonObject, to: JsonObject) = WriteAction.EditYaml("/apis/apps/v1/namespaces/shop/deployments/web", "shop", "web", from, to)
    assertTrue(makesPods(edit(deployment(1, "web:1"), deployment(2, "web:1"))))
    assertTrue(makesPods(edit(deployment(1, "web:1"), deployment(1, "web:2"))))
    assertFalse(makesPods(edit(deployment(2, "web:1"), deployment(1, "web:1"))))
    // An object with no pod template (a ConfigMap) makes none.
    val cm = Json.parseToJsonElement("""{"data": {"a": "1"}}""").jsonObject
    assertFalse(makesPods(edit(cm, Json.parseToJsonElement("""{"data": {"a": "2"}}""").jsonObject)))
  }

  @Test
  fun aFormMakesPodsWhenItChangesTheirTemplate() {
    fun edit(e: ObjectEdit) = WriteAction.Edit("/apis/apps/v1/namespaces/shop/deployments/web", "shop", "web", "1", e)
    assertTrue(makesPods(edit(ObjectEdit.Image("web", "web:2"))))
    assertTrue(makesPods(edit(ObjectEdit.Env("web", "LEVEL", "debug"))))
    assertTrue(makesPods(edit(ObjectEdit.Resources("web", "cpu", limit = false, "100m"))))
    val resize = WriteAction.Edit("/api/v1/namespaces/shop/pods/web-1", "shop", "web-1", "1", ObjectEdit.Resources("web", "cpu", limit = false, "100m"))
    assertFalse("a running pod is changed in place", makesPods(resize))
    assertEquals(AdmissionOp("UPDATE", "resize"), opBefore(resize, AdmissionTarget("", "v1", "pods", true, "shop", "web-1")))
  }
}
