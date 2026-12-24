package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pull errors as containerd and CRI-O write them and the kubelet repeats them. */
class ImagePullTest {
  private val image = "ghcr.io/acme/api:v3"

  private fun said(message: String, of: String? = image) = ImagePull.said(message, of)?.en()

  private fun containerd(end: String) =
    "Back-off pulling image \"$image\": ErrImagePull: rpc error: code = Unknown desc = failed to pull and unpack image \"$image\": failed to resolve reference \"$image\": $end"

  @Test
  fun anImageTheRegistryDoesNotHaveIsSaidMissing() {
    val missing = "ghcr.io/acme/api:v3 is not in its registry"
    assertEquals(missing, said(containerd("ghcr.io/acme/api:v3: not found")))
    assertEquals(missing, said("rpc error: code = Unknown desc = reading manifest v3 in ghcr.io/acme/api: manifest unknown"))
    // The registry does not say which of the two it is.
    val either = "ghcr.io/acme/api:v3 does not exist, or its registry wants credentials"
    assertEquals(either, said(containerd("pull access denied, repository does not exist or may require authorization: server message: insufficient_scope: authorization failed")))
  }

  @Test
  fun aRegistryThatRefusesOrLimitsThePullSaysSo() {
    val refused = "The registry of ghcr.io/acme/api:v3 refuses the pull: its credentials are missing, wrong or without the right"
    assertEquals(refused, said(containerd("failed to authorize: failed to fetch anonymous token: unexpected status from GET request to https://ghcr.io/token: 403 Forbidden")))
    assertEquals(refused, said("rpc error: code = Unknown desc = unable to retrieve auth token: invalid username/password: unauthorized: authentication required"))
    val limited = "The registry of ghcr.io/acme/api:v3 limits how often it is pulled, and the limit is reached"
    assertEquals(limited, said(containerd("unexpected status code 429 Too Many Requests - Server message: toomanyrequests: You have reached your unauthenticated pull rate limit.")))
  }

  @Test
  fun aRegistryOutOfReachIsNotAMissingImage() {
    val silent = "The registry of ghcr.io/acme/api:v3 does not answer the machine"
    for (end in
      listOf(
        "failed to do request: Head \"https://ghcr.io/v2/acme/api/manifests/v3\": dial tcp: lookup ghcr.io on 10.96.0.10:53: no such host",
        "failed to do request: Head \"https://ghcr.io/v2/acme/api/manifests/v3\": dial tcp 192.0.2.7:443: i/o timeout",
        "failed to do request: Head \"https://ghcr.io/v2/acme/api/manifests/v3\": dial tcp 192.0.2.7:443: connect: connection refused",
        "unexpected status from HEAD request to https://ghcr.io/v2/acme/api/manifests/v3: 503 Service Unavailable",
      )) assertEquals(end, silent, said(containerd(end)))
    val certificate = "The machine does not trust the certificate of the registry of ghcr.io/acme/api:v3"
    assertEquals(certificate, said(containerd("failed to do request: Head \"https://ghcr.io/v2/\": tls: failed to verify certificate: x509: certificate signed by unknown authority")))
  }

  @Test
  fun anImageThatDoesNotFitTheMachineSaysWhy() {
    val processor = "ghcr.io/acme/api:v3 has no build for the processor of the machine"
    assertEquals(processor, said("rpc error: code = NotFound desc = failed to pull and unpack image \"$image\": no match for platform in manifest: not found"))
    assertEquals(processor, said("choosing an image from manifest list docker://$image: no image found in image index for architecture arm64, variant \"v8\", OS linux"))
    assertEquals("The disk of the machine is full: ghcr.io/acme/api:v3 does not fit", said("failed to pull and unpack image \"$image\": failed to copy: write /var/lib/containerd/ingest/1/data: no space left on device"))
  }

  @Test
  fun theImageIsTheOneOfTheSpecElseTheOneTheMessageNames() {
    assertEquals("ghcr.io/acme/api:v3 is not in its registry", said(containerd("not found: $image: not found"), of = null))
    // A digest fills a line and tells nothing to read; one alone names the image.
    assertEquals("ghcr.io/acme/api:v3 is not in its registry", said(containerd("$image: not found"), of = "$image@sha256:0f1e2d3c4b5a69788796a5b4c3d2e1f00f1e2d3c4b5a69788796a5b4c3d2e1f0"))
    assertEquals("Shop Front is not a name an image can have", said("Failed to apply default image tag \"Shop Front\": couldn't parse image name \"Shop Front\": invalid reference format", of = null))
    assertNull(said("manifest unknown", of = null))
  }

  @Test
  fun whatLookoutHasNoWordsForStaysAsItCame() {
    assertNull(said("Back-off pulling image \"$image\""))
    assertNull(said(containerd("content digest sha256:0f1e: unexpected EOF")))
  }

  @Test
  fun aPodSaysItInWordsWhereItSaidTheKubelets() {
    fun pod(message: String) =
      KubePod(
        PodMeta(name = "api-1", namespace = "shop"),
        PodSpec(containers = listOf(ContainerSpec("app", image = image))),
        PodStatus(phase = "Pending", containerStatuses = listOf(ContainerStatus("app", state = ContainerState(waiting = StateWaiting("ImagePullBackOff", message))))),
      )
    assertEquals("ghcr.io/acme/api:v3 is not in its registry", PodTrouble.cause(pod(containerd("$image: not found")), log = null)?.en())
    assertEquals("Back-off pulling image", PodTrouble.cause(pod("Back-off pulling image"), log = null)?.en())
  }

  @Test
  fun everyWayThePullFailsIsAFailureOfTheImage() {
    for (reason in listOf("ErrImagePull", "ImagePullBackOff", "InvalidImageName", "ErrImageNeverPull", "ImageInspectError", "RegistryUnavailable", "SignatureValidationFailed")) {
      val pod = KubePod(PodMeta(name = "api-1", namespace = "shop"), status = PodStatus(phase = "Pending", containerStatuses = listOf(ContainerStatus("app", state = ContainerState(waiting = StateWaiting(reason))))))
      assertEquals(reason, pod.problem)
      assertEquals(reason, Reason.IMAGE, Reason.ofFailure(reason))
    }
  }
}
