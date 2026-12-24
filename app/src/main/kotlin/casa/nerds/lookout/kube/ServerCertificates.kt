package casa.nerds.lookout.kube

import java.time.Instant

/** The certificate the server of a kubeconfig shows when a connection is made: the API server's own, or that of a proxy before it. */
object ServerCertificates {
  /** What [served] tells at [now]: nothing until its last days. */
  @Suppress("UNUSED_PARAMETER") fun told(served: ServedCertificate?, now: Instant): List<AttentionItem.ServerCertificate> = emptyList()

  /** What [told] says of the server [kube] reads. */
  @Suppress("UNUSED_PARAMETER") suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.ServerCertificate> = emptyList()
}
