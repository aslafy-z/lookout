package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/**
 * The proof an ACME authority asks for each name of a Certificate before it issues it, a Challenge.
 * cert-manager makes a request of the Certificate, an Order of the request and a Challenge per
 * name: only the Challenge says why it does not pass. It goes once the certificate is issued.
 */
object CertManagerAcme {
  const val GROUP = "acme.cert-manager.io"
  const val CHALLENGE = "Challenge"
  const val CHALLENGES = "challenges"

  private const val VALID = "valid"

  /** The states a Challenge does not leave: a new Order makes a new one. */
  private val FAILED = setOf("invalid", "expired", "errored")

  /** The last Challenge of each name of [certificate] among [challenges], in the order of its names. */
  fun of(certificate: JsonObject, challenges: List<JsonObject>): Map<String, JsonObject> {
    val issuer = certificate.text("spec", "issuerRef", "name")
    val mine = challenges.filter { it.namespace() == certificate.namespace() && it.text("spec", "issuerRef", "name") == issuer }.groupBy(::name)
    val names = listOfNotNull(certificate.text("spec", "commonName")) + listOf("dnsNames", "ipAddresses").flatMap { certificate.list("spec", it).mapNotNull { n -> n.text() } }
    return names.distinct().mapNotNull { n -> mine[n]?.maxBy { it.text("metadata", "creationTimestamp").orEmpty() }?.let { n to it } }.toMap()
  }

  /** What holds [certificate] back, as the first of its [challenges] that does not pass says it: one that failed before one still tried. */
  fun reason(certificate: JsonObject, challenges: List<JsonObject>): String? {
    val told = of(certificate, challenges).filterValues { state(it) != VALID && !it.text("status", "reason").isNullOrBlank() }
    val (name, challenge) = (told.entries.firstOrNull { state(it.value) in FAILED } ?: told.entries.firstOrNull()) ?: return null
    return "$name, ${type(challenge)}: ${challenge.text("status", "reason")}"
  }

  /** The row of a [name] whose Certificate waits for [challenge], which it opens. */
  fun entry(name: String, challenge: JsonObject): Entry =
    Entry(name, raw(listOfNotNull(type(challenge), state(challenge)).joinToString(" · ")), ok = passed(challenge), target = challenge.text("metadata", "name")?.let { Ref(CHALLENGE, challenge.namespace(), it, GROUP) })

  /** A Challenge: whether it passed, why not, and where the authority looks for the proof. */
  fun challenge(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val passed = passed(obj)
    val presented = obj.text("status", "presented") == "true"
    val reason = obj.text("status", "reason")?.takeIf { it.isNotBlank() && passed != true }
    val host = obj.text("spec", "dnsName")
    val address = if (type(obj) == HTTP) obj.text("spec", "token")?.let { "http://$host/.well-known/acme-challenge/$it" } else null
    val issuer = CertManagerPages.issuerRef(obj.at("spec", "issuerRef"), ns)
    val order = obj.list("metadata", "ownerReferences").firstOrNull { it.at("kind")?.text() == ORDER }?.at("name")?.text()
    return KindPage(
      listOf(stat(type(obj), R.string.stat_type), stat(txt(if (presented) R.string.word_yes else R.string.word_no), R.string.stat_presented, !presented && passed != true)),
      listOfNotNull(
        host?.let { row(R.string.label_hostname, name(obj)) },
        address?.let { row(R.string.label_looked_for_at, it) },
        host?.takeIf { type(obj) == DNS }?.let { row(R.string.label_txt_record, "_acme-challenge.$it") },
        CertManagerPages.solver(obj.at("spec", "solver"))?.let { row(R.string.label_solver, it) },
        issuer?.let { row(R.string.label_issuer, "${it.kind}/${it.name}") },
      ),
      headline =
        txt(
          when (passed) {
            true -> R.string.state_passed
            false -> R.string.state_failed
            null -> R.string.state_pending
          }
        ),
      problem = reason?.let(::raw),
      health = if (passed == false) PageHealth.FAIL else if (reason != null) PageHealth.WARN else null,
      urls = address?.let { mapOf(raw(it) to it) }.orEmpty(),
      links = listOfNotNull(order?.let { txt(R.string.link_order) to Ref(ORDER, ns, it, GROUP) }, issuer?.let { txt(R.string.link_issuer) to it }),
    )
  }

  private const val ORDER = "Order"
  private const val HTTP = "HTTP-01"
  private const val DNS = "DNS-01"

  /** The name [challenge] proves, as the Certificate writes it: the one of a wildcard comes without its star. */
  private fun name(challenge: JsonObject): String = challenge.text("spec", "dnsName").orEmpty().let { if (challenge.text("spec", "wildcard") == "true") "*.$it" else it }

  private fun type(challenge: JsonObject): String = challenge.text("spec", "type").orEmpty()

  private fun state(challenge: JsonObject): String? = challenge.text("status", "state")?.ifEmpty { null }

  /** Null while it is still tried. */
  private fun passed(challenge: JsonObject): Boolean? =
    when (state(challenge)) {
      VALID -> true
      in FAILED -> false
      else -> null
    }
}
