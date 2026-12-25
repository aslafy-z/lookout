package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** The certificates hosts are served with, from the Secrets an Ingress or a Gateway names: of what is read, only the names and the end of `tls.crt` are kept. */
object HostTls {

  /** What the Secret of a certificate holds. */
  sealed interface Held {
    data class Certificate(val served: ServedCertificate) : Held

    /** The Secret is there, without a certificate that reads. */
    data object Empty : Held

    data object Missing : Held

    /** The credentials may not read it. */
    data object Refused : Held
  }

  /** Where the certificate of [host], null for any, comes from, under the [title] of its lines: one of [secrets], or the controller's own when there is none. */
  data class Served(val host: String?, val title: String, val secrets: List<Ref>)

  /** A certificate under its [title]: its line, and what is wrong with it. */
  class Line(val title: String, val entry: Entry, val state: ObjectState?)

  /** What the Secrets of [served] hold; one whose read failed is left out. */
  suspend fun read(client: KubeClient, served: List<Served>): Map<Ref, Held> = coroutineScope {
    served.flatMap { it.secrets }.distinct().map { secret -> async { one(client, secret)?.let { secret to it } } }.awaitAll().filterNotNull().toMap()
  }

  private suspend fun one(client: KubeClient, secret: Ref): Held? =
    runCatching { client.raw(KubeClient.collection("/api/v1", "secrets", secret.namespace) + "/" + secret.name) }
      .fold(
        { it.at("data", "tls.crt")?.text()?.let(::certificate)?.let(Held::Certificate) ?: Held.Empty },
        { e ->
          when ((e as? KubeApiException)?.code) {
            404 -> Held.Missing
            403 -> Held.Refused
            else -> null
          }
        },
      )

  private fun certificate(base64: String): ServedCertificate? = runCatching { Base64.getDecoder().decode(base64).decodeToString() }.getOrNull()?.let(ServedCertificate::of)

  /**
   * A line per certificate of each of [served], which opens its Secret: when it ends, or why a client
   * refuses it, as [held] tells. Where the host does not tell which one it is, for any host or for one
   * with several, the line says the names it is made for.
   */
  fun lines(served: List<Served>, held: Map<Ref, Held>, now: Instant): List<Line> =
    served.distinct().flatMap { s ->
      if (s.secrets.isEmpty()) return@flatMap listOf(ObjectState(txt(R.string.tls_of_controller), null, null).let { Line(s.title, Entry(s.title, it.headline), it) })
      val certificates = s.secrets.mapNotNull { (held[it] as? Held.Certificate)?.served }
      val covered = s.host == null || certificates.any { it.covers(s.host) }
      s.secrets.map { secret ->
        val holds = held[secret]
        val state = holds?.let { state(it, secret.name, covered, now) }
        val names = (holds as? Held.Certificate)?.takeIf { covered && (s.host == null || s.secrets.size > 1) }?.let { names(it.served) }
        val ok = if (state?.health == PageHealth.FAIL) false else true.takeIf { holds is Held.Certificate && state?.health == null }
        Line(s.title, Entry(s.title, listOfNotNull(names, state?.headline).takeIf { it.isNotEmpty() }?.joined(" · "), ok = ok, target = secret, look = state?.health == PageHealth.WARN), state)
      }
    }

  private fun names(certificate: ServedCertificate): Txt? = certificate.names.takeIf { it.isNotEmpty() }?.let { raw(few(it, 3)) }

  private fun state(held: Held, secret: String, covered: Boolean, now: Instant): ObjectState =
    when (held) {
      is Held.Certificate -> state(held.served, covered, now)
      Held.Missing -> ObjectState(txt(R.string.tls_no_secret, secret), null, PageHealth.FAIL)
      Held.Empty -> ObjectState(txt(R.string.tls_no_certificate, secret), null, PageHealth.FAIL)
      Held.Refused -> ObjectState(txt(R.string.tls_refused), null, null)
    }

  private fun state(certificate: ServedCertificate, covered: Boolean, now: Instant): ObjectState {
    val end = Instant.ofEpochSecond(certificate.end.expires)
    val left = certificate.end.left(now.epochSecond)
    return when {
      left == CertificateEnd.Left.Over -> ObjectState(txt(R.string.tls_ended, ObjectFacts.ago(end, now)), null, PageHealth.FAIL)
      !covered -> ObjectState(txt(R.string.tls_other_names, names(certificate) ?: raw("")), null, PageHealth.FAIL)
      else -> ObjectState(txt(R.string.tls_ends_in, ObjectFacts.age(Duration.between(now, end))), null, PageHealth.WARN.takeIf { left is CertificateEnd.Left.Soon })
    }
  }

  /** The state of the page whose certificates are [lines]: the worst one, red when every one has a trouble; null when none has. */
  fun lead(lines: List<Line>): ObjectState? {
    val failing = lines.filter { it.state?.health == PageHealth.FAIL }
    val worst = failing.firstOrNull() ?: lines.firstOrNull { it.state?.health == PageHealth.WARN } ?: return null
    val said: Txt = worst.state?.headline ?: return null
    return ObjectState(txt(R.string.tls_certificate_of, worst.title, said), null, if (failing.size == lines.size) PageHealth.FAIL else PageHealth.WARN)
  }
}
