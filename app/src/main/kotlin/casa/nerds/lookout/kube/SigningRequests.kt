package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The page of a CertificateSigningRequest: who asks the cluster for a certificate, for which names, and where it stands. */
object SigningRequests {
  const val GROUP = "certificates.k8s.io"

  @Suppress("UNUSED_PARAMETER")
  fun page(obj: JsonObject): KindPage = KindPage()
}
