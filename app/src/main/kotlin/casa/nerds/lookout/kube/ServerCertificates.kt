package casa.nerds.lookout.kube

import java.time.Instant

/** The certificate the server of a kubeconfig shows when a connection is made: the API server's own, or that of a proxy before it. */
object ServerCertificates {
  /** What [served] tells at [now]: nothing until its last days. */
  fun told(served: ServedCertificate?, now: Instant): List<AttentionItem.ServerCertificate> {
    val end = served?.end ?: return emptyList()
    val left = end.left(now.epochSecond)
    return if (left == CertificateEnd.Left.Fine) emptyList() else listOf(AttentionItem.ServerCertificate(end.expires, ended = left == CertificateEnd.Left.Over))
  }

  /** What [told] says of the server [kube] reads. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.ServerCertificate> = told(kube.served(), now)
}
