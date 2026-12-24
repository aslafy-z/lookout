package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The certificates an Ingress serves its hosts with, from the Secrets its TLS sections name: of what is read, only the names and the end of `tls.crt` are kept. */
object IngressTls {

  /** What the Secret of a TLS section holds. */
  sealed interface Held {
    data class Certificate(val served: ServedCertificate) : Held

    /** The Secret is there, without a certificate that reads. */
    data object Empty : Held

    data object Missing : Held

    /** The credentials may not read it. */
    data object Refused : Held
  }

  /** The certificate of a [host] ("*" for a section without one): its line, and what is wrong with it. */
  class Line(val host: String, val entry: Entry, val state: ObjectState?)

  /** What the Secrets [ingress] names hold, by name; one whose read failed is left out. */
  suspend fun read(client: KubeClient, ingress: JsonObject): Map<String, Held> = coroutineScope {
    val namespace = ingress.text("metadata", "namespace") ?: return@coroutineScope emptyMap()
    val names = ingress.list("spec", "tls").mapNotNull(::secretOf).distinct()
    names.map { name -> async { one(client, namespace, name)?.let { name to it } } }.awaitAll().filterNotNull().toMap()
  }

  private suspend fun one(client: KubeClient, namespace: String, name: String): Held? =
    runCatching { client.raw(KubeClient.collection("/api/v1", "secrets", namespace) + "/" + name) }
      .fold(
        { secret -> secret.at("data", "tls.crt")?.text()?.let(::certificate)?.let(Held::Certificate) ?: Held.Empty },
        { e ->
          when ((e as? KubeApiException)?.code) {
            404 -> Held.Missing
            403 -> Held.Refused
            else -> null
          }
        },
      )

  private fun certificate(base64: String): ServedCertificate? = runCatching { Base64.getDecoder().decode(base64).decodeToString() }.getOrNull()?.let(ServedCertificate::of)

  private fun secretOf(section: JsonElement): String? = section.text("secretName")?.ifEmpty { null }

  /** A line per host of each TLS section of [ingress], which opens its Secret: when its certificate ends, or why a client refuses it, as [held] tells. */
  fun lines(ingress: JsonObject, held: Map<String, Held>, now: Instant): List<Line> {
    val namespace = ingress.text("metadata", "namespace")
    return ingress
      .list("spec", "tls")
      .flatMap { section -> section.list("hosts").mapNotNull { it.text() }.ifEmpty { listOf(ANY) }.map { it to secretOf(section) } }
      .distinct()
      .map { (host, secret) ->
        val state = if (secret == null) ObjectState(txt(R.string.tls_of_controller), null, null) else held[secret]?.let { state(it, host, secret, now) }
        val ok = if (state?.health == PageHealth.FAIL) false else true.takeIf { secret != null && held[secret] is Held.Certificate && state?.health == null }
        Line(host, Entry(host, state?.headline, ok = ok, target = secret?.let { Ref("Secret", namespace, it) }, look = state?.health == PageHealth.WARN), state)
      }
  }

  private fun state(held: Held, host: String, secret: String, now: Instant): ObjectState =
    when (held) {
      is Held.Certificate -> state(held.served, host, now)
      Held.Missing -> ObjectState(txt(R.string.tls_no_secret, secret), null, PageHealth.FAIL)
      Held.Empty -> ObjectState(txt(R.string.tls_no_certificate, secret), null, PageHealth.FAIL)
      Held.Refused -> ObjectState(txt(R.string.tls_refused), null, null)
    }

  private fun state(certificate: ServedCertificate, host: String, now: Instant): ObjectState {
    val end = Instant.ofEpochSecond(certificate.end.expires)
    val left = certificate.end.left(now.epochSecond)
    return when {
      left == CertificateEnd.Left.Over -> ObjectState(txt(R.string.tls_ended, ObjectFacts.ago(end, now)), null, PageHealth.FAIL)
      host != ANY && !certificate.covers(host) -> ObjectState(txt(R.string.tls_other_names, certificate.names.joinToString(limit = 3, truncated = "…")), null, PageHealth.FAIL)
      else -> ObjectState(txt(R.string.tls_ends_in, ObjectFacts.age(Duration.between(now, end))), null, PageHealth.WARN.takeIf { left is CertificateEnd.Left.Soon })
    }
  }

  /** The state of the page whose certificates are [lines]: the worst one, red when every host has a trouble; null when none has. */
  fun lead(lines: List<Line>): ObjectState? {
    val failing = lines.filter { it.state?.health == PageHealth.FAIL }
    val worst = failing.firstOrNull() ?: lines.firstOrNull { it.state?.health == PageHealth.WARN } ?: return null
    val said: Txt = worst.state?.headline ?: return null
    return ObjectState(txt(R.string.tls_certificate_of, worst.host, said), null, if (failing.size == lines.size) PageHealth.FAIL else PageHealth.WARN)
  }

  private const val ANY = "*"
}
