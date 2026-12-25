package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.txt

/**
 * The way from the API server to the kubelet of a machine, which logs, shells, forwards and the
 * use of a machine go through. When it fails, the API server is well and answers a 5xx.
 */
object KubeletWay {
  /** How the API server starts what it says of a log it could not ask for, of a shell or a forward it could not open, and of a page of the kubelet it could not proxy. */
  private val FAILED = Regex("""^Get "https://\S+/containerLogs/|^error dialing backend: |error trying to reach service: .*:10250\b""")

  /** The alert of a kubelet that has no certificate to answer with. */
  private const val NO_CERTIFICATE = "remote error: tls: internal error"

  /** What [message], the words of the API server, means when it is about that way; null when it is about something else. */
  fun said(message: String): Txt? =
    when {
      !FAILED.containsMatchIn(message) -> null
      NO_CERTIFICATE in message -> txt(R.string.kubelet_no_certificate)
      "x509: " in message -> txt(R.string.kubelet_untrusted)
      else -> txt(R.string.kubelet_unreached)
    }

  /** [message] in plain words when it is about that way, else as it is. */
  fun told(message: String?): String? = message?.let(::said)?.let(Words::say) ?: message
}
