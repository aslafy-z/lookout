package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.settingUp
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.integrations.Conditions.why
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The pages of cert-manager's kinds and what is wrong with them, each read from one object's JSON. */
object CertManagerPages {
  const val GROUP = "cert-manager.io"

  /** A certificate this close to its end should have been renewed already. */
  val EXPIRY_WARNING: Duration = Duration.ofDays(7)

  /** How many failed renewals are more than a passing refusal. */
  private const val RETRIED = 2

  /** cert-manager starts a renewal the minute it is due: one that waits longer than this is stuck. */
  private val LATE: Duration = Duration.ofDays(1)

  /**
   * Why a Certificate needs a person: it is not Ready, it expired, or it is not renewed: its
   * renewal failed [RETRIED] times, is [LATE], or is due within [EXPIRY_WARNING] of its end. A
   * short-lived certificate whose renewal is still ahead is working as planned. [challenges] are
   * those of its authority, which say why better than the Certificate.
   */
  fun certificateTrouble(obj: JsonObject, now: Instant, challenges: List<JsonObject> = emptyList()): Trouble? {
    val notAfter = time(obj.at("status", "notAfter"))
    val reason = heldBy(obj, challenges)
    val said = reason?.let { ": $it" }.orEmpty()
    if (notAfter != null && !notAfter.isAfter(now)) return Trouble(txt(R.string.intg_expired_ago, ObjectFacts.ago(notAfter, now)) + said, failing = true)
    val ready = obj.condition("Ready")
    if (!ready.isTrue()) {
      if (settingUp(obj, now)) return null
      // A failed issuance says why; the Ready condition only says that there is no certificate.
      return Trouble((reason ?: why(ready))?.let(::raw) ?: txt(R.string.state_not_ready), failing = true)
    }
    if (notAfter == null) return null
    val left = Duration.between(now, notAfter)
    val attempts = failedAttempts(obj)
    if (attempts >= RETRIED) return Trouble(plural(R.plurals.intg_renewal_failed, attempts, attempts, ObjectFacts.age(left)) + said, failing = false)
    val late = time(obj.at("status", "renewalTime"))?.let { Duration.between(it, now) } ?: Duration.ZERO
    return if (late > LATE || (left <= EXPIRY_WARNING && !late.isNegative)) Trouble(txt(R.string.intg_expires_not_renewed, ObjectFacts.age(left)) + said, failing = false) else null
  }

  /** What the last issuance of [obj] failed on, or what the one that runs waits for: null when neither says. */
  private fun heldBy(obj: JsonObject, challenges: List<JsonObject>): String? = CertManagerAcme.reason(obj, challenges) ?: failedOn(obj)

  /** What the last issuance of [obj] failed on, in the words of cert-manager; null when it did not fail. */
  fun failedOn(obj: JsonObject): String? = failure(obj).text("message")?.ifEmpty { null }

  /** The Issuing condition of a Certificate whose last issuance failed: it is over, for a reason of the request ("Failed", "Denied"), not "Issued". */
  private fun failure(obj: JsonObject): JsonElement? = obj.condition("Issuing")?.takeIf { !it.isTrue() && it.at("reason")?.text() != "Issued" }

  /** How many issuances of [obj] failed in a row: cert-manager clears the count once one succeeds. */
  private fun failedAttempts(obj: JsonObject): Int = obj.at("status").int("failedIssuanceAttempts") ?: 0

  /** Whether [obj] is being issued or could not be: its request and its challenges say more of it. */
  fun unsettled(obj: JsonObject): Boolean = !obj.condition("Ready").isTrue() || obj.condition("Issuing").isTrue() || failedAttempts(obj) > 0

  /**
   * The issuer [obj] waits for: that of a Certificate which was never issued and whose last
   * issuance did not fail. Null for one an issuer of another group signs.
   */
  fun certificateWaitsFor(obj: JsonObject): Subject? {
    if (obj.condition("Ready").isTrue() || obj.at("status", "notAfter") != null || failure(obj) != null) return null
    return issuerRef(obj.at("spec", "issuerRef"), obj.namespace())?.takeIf { it.group == GROUP }?.let { Subject(it.kind, it.namespace.orEmpty(), it.name) }
  }

  /** Why an Issuer or ClusterIssuer needs a person: it is not Ready, so it signs nothing. */
  fun issuerTrouble(obj: JsonObject, now: Instant): Trouble? {
    val ready = obj.condition("Ready")
    if (ready.isTrue() || settingUp(obj, now)) return null
    return Trouble(why(ready)?.let(::raw) ?: txt(R.string.intg_no_ready_condition), failing = true)
  }

  /** What a Certificate that is [unsettled] is told with: its last [request], by name, and the [challenges] of its namespace. */
  data class Issuance(val request: String? = null, val challenges: List<JsonObject> = emptyList())

  /** A Certificate: whether it is Ready, when it ends and renews, its names, issuer and secret, and what holds its [issuance] back. */
  fun certificate(obj: JsonObject, now: Instant = Instant.now(), issuance: Issuance = Issuance()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val ready = obj.condition("Ready").isTrue()
    val notAfter = time(status?.at("notAfter"))
    val renewal = time(status?.at("renewalTime"))
    val trouble = certificateTrouble(obj, now, issuance.challenges)
    val challenges = CertManagerAcme.of(obj, issuance.challenges)
    val expired = notAfter != null && !notAfter.isAfter(now)
    val stats =
      listOfNotNull(
        stat(readiness(ready), R.string.stat_status, !ready),
        notAfter?.let { if (expired) Stat(ObjectFacts.ago(it, now), txt(R.string.stat_expired), failed = true) else stat(ObjectFacts.age(Duration.between(now, it)), R.string.stat_to_expiry, trouble != null && ready) },
        renewal?.takeIf { !expired }?.let {
          if (it.isAfter(now)) stat(ObjectFacts.age(Duration.between(now, it)), R.string.stat_to_renewal) else stat(ObjectFacts.ago(it, now), R.string.stat_renewal_due, trouble != null)
        },
      )
    val issuer = issuerRef(spec?.at("issuerRef"), ns)
    val secret = spec?.at("secretName")?.text()
    val key = listOfNotNull(spec?.at("privateKey", "algorithm")?.text(), spec?.at("privateKey", "size")?.text()).joinToString(" ")
    val rows =
      listOfNotNull(
        notAfter?.let { row(R.string.label_not_after, ObjectFacts.moment(it, now)) },
        renewal?.let { row(R.string.label_renewal_time, ObjectFacts.moment(it, now)) },
        time(status?.at("notBefore"))?.let { row(R.string.label_not_before, ObjectFacts.moment(it, now)) },
        issuer?.let { row(R.string.label_issuer, "${it.kind}/${it.name}") },
        secret?.let { row(R.string.label_secret, it) },
        spec?.at("commonName")?.text()?.let { row(R.string.label_common_name, it) },
        spec?.at("duration")?.text()?.let { d -> row(R.string.label_duration, listOfNotNull(raw(durationSaid(d)), spec.at("renewBefore")?.text()?.let { txt(R.string.intg_renewed_before_end, durationSaid(it)) }).joined(" · ")) },
        key.takeIf { it.isNotEmpty() }?.let { row(R.string.label_key, it) },
        status?.at("revision")?.text()?.let { row(R.string.label_revision, it) },
        status?.at("failedIssuanceAttempts")?.text()?.takeIf { it != "0" }?.let { n ->
          row(R.string.label_failed_attempts, listOfNotNull(raw(n), time(status.at("lastFailureTime"))?.let { txt(R.string.intg_last, ObjectFacts.ago(it, now)) }).joined(" · "))
        },
      )
    val names = listOf("dnsNames", "ipAddresses", "uris", "emailAddresses").flatMap { k -> spec.list(k).mapNotNull { it.text() } }
    return KindPage(
      stats,
      rows,
      txt(R.string.list_names),
      names.map { name -> challenges[name]?.let { CertManagerAcme.entry(name, it) } ?: Entry(name) },
      headline =
        if (notAfter != null && expired) txt(R.string.intg_expired_ago, ObjectFacts.ago(notAfter, now))
        else txt(
          when {
            !ready -> if (trouble == null) R.string.state_issuing else R.string.state_not_ready
            trouble != null -> if (notAfter != null && Duration.between(now, notAfter) <= EXPIRY_WARNING) R.string.state_expiring else R.string.state_not_renewed
            else -> R.string.state_ready
          }
        ),
      // Since when it is expired is in the headline.
      problem = if (expired) heldBy(obj, issuance.challenges)?.let(::raw) else trouble?.message,
      health = trouble?.health,
      links =
        listOfNotNull(
          issuer?.let { txt(R.string.link_issuer) to it },
          secret?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) },
          issuance.request?.let { txt(R.string.link_request) to Ref("CertificateRequest", ns, it, GROUP) },
        ),
    )
  }

  /** An Issuer or ClusterIssuer: whether it is Ready, and what kind of authority it asks. */
  fun issuer(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec") as? JsonObject
    val type = ISSUER_TYPES.firstOrNull { spec?.containsKey(it.first) == true }
    val conf = type?.let { spec?.get(it.first) }
    val ready = obj.condition("Ready")
    val ok = ready.isTrue()
    val solvers = conf.list("solvers").mapNotNull(::solver)
    val rows =
      listOfNotNull(
        conf?.at("server")?.text()?.let { row(R.string.label_server, it) },
        conf?.at("email")?.text()?.let { row(R.string.label_email, it) },
        solvers.takeIf { it.isNotEmpty() }?.let { row(R.string.label_solvers, it.joinToString("\n")) },
        conf?.at("secretName")?.text()?.let { row(R.string.label_ca_secret, it) },
        conf?.at("path")?.text()?.let { row(R.string.label_path, it) },
        conf?.at("zone")?.text()?.let { row(R.string.label_zone, it) },
        obj.at("status", "acme", "uri")?.text()?.let { row(R.string.label_acme_account, it) },
      )
    // A ClusterIssuer keeps its secrets in the namespace cert-manager is set up with, which its object does not say.
    val links =
      if (ns == null) emptyList()
      else
        listOfNotNull(
          conf?.at("secretName")?.text()?.let { txt(R.string.link_ca) to Ref("Secret", ns, it) },
          conf?.at("privateKeySecretRef", "name")?.text()?.let { txt(R.string.link_account_key) to Ref("Secret", ns, it) },
        )
    return KindPage(
      listOf(stat(readiness(ok), R.string.stat_status, !ok), stat(type?.second ?: txt(R.string.state_unknown), R.string.stat_type)),
      rows,
      headline = readiness(ok),
      problem = if (ok) null else why(ready)?.let(::raw) ?: txt(R.string.intg_no_ready_condition),
      links = links,
    )
  }

  /** A CertificateRequest: whether it was approved, whether the certificate was issued, and for whom. */
  fun certificateRequest(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val denied = obj.condition("Denied")
    val invalid = obj.condition("InvalidRequest")
    val ready = obj.condition("Ready")
    val approved = obj.condition("Approved").isTrue()
    val issued = ready.isTrue()
    val failed = ready?.at("reason")?.text() == "Failed" || invalid.isTrue()
    val issuer = issuerRef(spec?.at("issuerRef"), ns)
    val owners = obj.list("metadata", "ownerReferences").filter { it.at("kind")?.text() == "Certificate" }.mapNotNull { it.at("name")?.text() }
    val rows =
      listOfNotNull(
        issuer?.let { row(R.string.label_issuer, "${it.kind}/${it.name}") },
        spec?.at("username")?.text()?.let { row(R.string.label_requested_by, it) },
        spec?.at("duration")?.text()?.let { row(R.string.label_duration, durationSaid(it)) },
        spec.list("usages").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_usages, it.joinToString()) },
        spec?.at("isCA")?.text()?.takeIf { it == "true" }?.let { row(R.string.label_certificate_authority, txt(R.string.word_yes)) },
      )
    return KindPage(
      listOf(
        stat(txt(if (denied.isTrue()) R.string.state_denied else if (approved) R.string.state_approved else R.string.state_pending), R.string.stat_approval, denied.isTrue()),
        stat(if (issued) txt(R.string.state_issued) else ready?.at("reason")?.text()?.let(::raw) ?: txt(R.string.state_pending), R.string.stat_certificate, failed || denied.isTrue()),
      ),
      rows,
      headline =
        txt(
          when {
            denied.isTrue() -> R.string.state_denied
            failed -> R.string.state_failed
            issued -> R.string.state_issued
            approved -> R.string.intg_approved_not_issued
            else -> R.string.intg_waiting_for_approval
          }
        ),
      problem =
        when {
          denied.isTrue() -> why(denied)?.let(::raw) ?: txt(R.string.intg_request_denied)
          failed -> (if (invalid.isTrue()) why(invalid) else why(ready))?.let(::raw) ?: txt(R.string.intg_issuer_failed_request)
          else -> null
        },
      links = owners.map { txt(R.string.link_certificate) to Ref("Certificate", ns, it, GROUP) } + listOfNotNull(issuer?.let { txt(R.string.link_issuer) to it }),
    )
  }

  /** How [solver] of an ACME issuer answers a challenge: its type, and the provider it goes through. */
  internal fun solver(solver: JsonElement?): String? =
    listOf("dns01", "http01").firstNotNullOfOrNull { type -> (solver.at(type) as? JsonObject)?.let { c -> "$type ${c.keys.filter { it != "cnameStrategy" }.joinToString()}".trim() } }

  internal fun issuerRef(ref: JsonElement?, ns: String?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    val kind = ref.at("kind")?.text() ?: "Issuer"
    return Ref(kind, ns.takeIf { kind != "ClusterIssuer" }, name, ref.at("group")?.text()?.ifEmpty { null } ?: GROUP)
  }

  /** The kinds of authority an issuer asks, by the field of its spec; the names of products stay as they are. */
  private val ISSUER_TYPES = listOf("acme" to raw("ACME"), "ca" to raw("CA"), "selfSigned" to txt(R.string.intg_self_signed), "vault" to raw("Vault"), "venafi" to raw("Venafi"))

  private fun readiness(ready: Boolean): Txt = txt(if (ready) R.string.state_ready else R.string.state_not_ready)
}
