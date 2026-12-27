package casa.nerds.lookout.page

import casa.nerds.lookout.R
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CausesTest {
  private val order =
    "The certificate request has failed to complete and will be retried: Failed to wait for order resource \"mqtt-3-1041887230\" to become ready: order is in \"errored\" state: "
  private val upjet =
    "create failed: async create failed: failed to create the resource: [{0 error sending POST request to https://sso.example.com/admin/realms/lab/clients: 409 Conflict. Response body: {\"errorMessage\":\"Client grafana already exists\"}  []}]"

  @Test
  fun aCertificateSaysWhatStoppedItsOrder() = assertEquals("DNS record for \"mqtt.example.com\" not yet propagated", Causes.of(order + "DNS record for \"mqtt.example.com\" not yet propagated"))

  @Test
  fun aCrossplaneResourceSaysWhatItsProviderWasTold() {
    val cause = "409 Conflict. Response body: {\"errorMessage\":\"Client grafana already exists\"}"
    assertEquals(cause, Causes.of(upjet))
    assertEquals(cause, Causes.of("ReconcileError: $upjet"))
    assertEquals("cannot get credentials", Causes.of("ReconcileError: connect failed: cannot get credentials"))
  }

  @Test
  fun aWarningOfAProviderIsNotTheCause() {
    val said = "async create failed: failed to create the resource: [{1 Argument is deprecated  []} {0 creating S3 Bucket: BucketAlreadyExists  []}]"
    assertEquals("creating S3 Bucket: BucketAlreadyExists", Causes.of(said))
    assertEquals("warnings alone", "Argument is deprecated", Causes.of("create failed: [{1 Argument is deprecated  []}]"))
  }

  @Test
  fun aHelmReleaseSaysWhatStoppedIt() {
    val immutable = "Deployment.apps \"shop\" is invalid: spec.selector: Invalid value: "
    val selector = "{\"matchLabels\":{\"app.kubernetes.io/instance\":\"shop\",\"app.kubernetes.io/name\":\"shop\"}}: field is immutable"
    val told = "$immutable{…}: field is immutable"
    assertEquals(told, Causes.of("Upgrade \"shop\" failed: cannot patch \"shop\" with kind Deployment: $immutable$selector"))
    assertEquals(told, Causes.of("Upgrade \"shop\" failed: server-side apply failed for object apps/shop apps/v1, Kind=Deployment: $immutable$selector"))
    assertEquals("services \"shop\" is forbidden", Causes.of("Release \"shop\" failed: server-side apply failed for object apps/shop /v1, Kind=Service: services \"shop\" is forbidden"))
    assertEquals("context deadline exceeded", Causes.of("Helm upgrade failed for release apps/shop with chart shop@1.2.0: context deadline exceeded"))
    // As older API servers print the value, and a short one that stays.
    assertEquals(told, Causes.of(immutable + "v1.LabelSelector{MatchLabels:map[string]string{\"app\":\"shop\"}, MatchExpressions:[]v1.LabelSelectorRequirement(nil)}: field is immutable"))
    assertEquals("$immutable{\"a\":1}: field is immutable", Causes.of("$immutable{\"a\":1}: field is immutable"))
    // Two refused fields: each value has its own reason, and only the long one is cut.
    val labels = "[spec.template.metadata.labels: Invalid value: {\"app\":\"new\"}: `selector` does not match template `labels`, spec.selector: Invalid value: "
    assertEquals(labels + "{…}: field is immutable]", Causes.of("$labels$selector]"))
  }

  @Test
  fun aPodThatCannotStartSaysWhatStoppedIt() {
    val sandbox = "FailedCreatePodSandBox: Failed to create pod sandbox: rpc error: code = Unknown desc = "
    val plugin = "plugin type=\"cilium-cni\" name=\"cilium\" failed (add): unable to connect to Cilium agent"
    assertEquals("FailedCreatePodSandBox: $plugin", Causes.of(sandbox + "failed to setup network for sandbox \"${"4f".repeat(32)}\": " + plugin))
    val crio = "failed to create pod network sandbox k8s_web-1_shop_6f1d_0(9c41): error adding pod shop_web-1 to CNI network \"multus-cni-network\": "
    assertEquals("as CRI-O writes it", "FailedCreatePodSandBox: $plugin", Causes.of(sandbox + crio + plugin))
    assertEquals("FailedCreatePodSandBox: failed to get sandbox image \"pause:3.10\"", Causes.of(sandbox + "failed to get sandbox image \"pause:3.10\""))
  }

  @Test
  fun aVolumeSaysWhatItsDriverAnswered() {
    val volume = "volume \"pvc-6a1d0f7e\" : "
    assertEquals("FailedMount: rbd: map failed: timed out", Causes.of("FailedMount: MountVolume.MountDevice failed for ${volume}rpc error: code = Internal desc = rbd: map failed: timed out"))
    assertEquals("FailedAttachVolume: too many volumes", Causes.of("FailedAttachVolume: AttachVolume.Attach failed for ${volume}rpc error: code = ResourceExhausted desc = too many volumes"))
    assertEquals("FailedMount: secret \"web-tls\" not found", Causes.of("FailedMount: MountVolume.SetUp failed for volume \"tls\" : secret \"web-tls\" not found"))
    for (step in listOf("", "Failed to provision volume with StorageClass \"fast\": ", "Volume provisioning failed with infeasible error. Retries will be delayed. "))
      assertEquals("ProvisioningFailed: no space left", Causes.of("ProvisioningFailed: ${step}rpc error: code = ResourceExhausted desc = no space left"))
    val attached = "FailedAttachVolume: Multi-Attach error for volume \"pvc-6a1d0f7e\""
    assertEquals("nothing before the cause", attached, Causes.of(attached))
  }

  @Test
  fun anOrderThatSaysNoMoreKeepsItsState() = assertEquals("order is in \"invalid\" state:", Causes.of(order.replace("errored", "invalid")))

  @Test
  fun anAutoscalerSaysWhatItsControllerWasTold() {
    val step = "FailedGetExternalMetric: the HPA was unable to compute the replica count: failed to get external metric job:lag: "
    assertEquals("unable to parse the selector", Causes.of(step + "unable to parse the selector"))
  }

  @Test
  fun aMessageNothingKnownWrapsStaysWhole() {
    for (said in listOf("failed to get disk usage: permission denied", "CrashLoopBackOff", "failed to provision volume: no space left []}]", " spaces kept ", "")) assertEquals(said, Causes.of(said))
  }

  @Test
  fun lookoutsWordsStayBeforeTheCause() {
    val said = txt(R.string.intg_expires_not_renewed, "2 d")
    assertEquals(said.en() + ": no address", Causes.of(said + (": " + order + "no address")).en())
    assertEquals(said, Causes.of(said))
  }

  @Test
  fun aCardStartsAtTheCauseAndKeepsTheWholeMessage() {
    val card = PageProblem.card(raw("Not ready"), raw(upjet), PageHealth.FAIL)!!
    assertTrue(card.body!!.en().startsWith("409 Conflict"))
    assertEquals(upjet, card.detail!!.en())
    assertEquals("a card with no details keeps every word", "ReconcileError: no key", PageProblem.card(raw("Not synced"), raw("ReconcileError: no key"), PageHealth.FAIL)!!.body!!.en())
  }
}
