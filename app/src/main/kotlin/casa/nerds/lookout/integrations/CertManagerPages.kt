package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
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
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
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

  /**
   * Why a Certificate needs a person: it is not Ready, it expired, or it is within
   * [EXPIRY_WARNING] of its end with its renewal time already past. A short-lived certificate
   * whose renewal is still ahead is working as planned.
   */
  fun certificateTrouble(obj: JsonObject, now: Instant): Trouble? {
    val notAfter = time(obj.at("status", "notAfter"))
    if (notAfter != null && !notAfter.isAfter(now)) return Trouble(txt(R.string.intg_expired_ago, ObjectFacts.ago(notAfter, now)), failing = true)
    val ready = obj.condition("Ready")
    val failure = obj.condition("Issuing")?.takeIf { it.at("reason")?.text() == "Failed" }?.at("message")?.text()
    if (!ready.isTrue()) {
      if (settingUp(obj, now)) return null
      // A failed issuance says why; the Ready condition only says that there is no certificate.
      return Trouble((failure ?: why(ready))?.let(::raw) ?: txt(R.string.state_not_ready), failing = true)
    }
    val renewal = time(obj.at("status", "renewalTime"))
    if (notAfter != null && Duration.between(now, notAfter) <= EXPIRY_WARNING && (renewal == null || !renewal.isAfter(now))) {
      return Trouble(txt(R.string.intg_expires_not_renewed, ObjectFacts.age(Duration.between(now, notAfter))) + failure?.let { ": $it" }.orEmpty(), failing = false)
    }
    return null
  }

  /**
   * The issuer [obj] waits for: that of a Certificate which was never issued and whose last
   * issuance did not fail. Null for one an issuer of another group signs.
   */
  fun certificateWaitsFor(obj: JsonObject): Subject? {
    if (obj.condition("Ready").isTrue() || obj.at("status", "notAfter") != null || obj.condition("Issuing")?.at("reason")?.text() == "Failed") return null
    return issuerRef(obj.at("spec", "issuerRef"), obj.namespace())?.takeIf { it.group == GROUP }?.let { Subject(it.kind, it.namespace.orEmpty(), it.name) }
  }

  /** Why an Issuer or ClusterIssuer needs a person: it is not Ready, so it signs nothing. */
  fun issuerTrouble(obj: JsonObject, now: Instant): Trouble? {
    val ready = obj.condition("Ready")
    if (ready.isTrue() || settingUp(obj, now)) return null
    return Trouble(why(ready)?.let(::raw) ?: txt(R.string.intg_no_ready_condition), failing = true)
  }

  /** A Certificate: whether it is Ready, when it ends and renews, its names, issuer and secret. */
  fun certificate(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val ready = obj.condition("Ready").isTrue()
    val notAfter = time(status?.at("notAfter"))
    val renewal = time(status?.at("renewalTime"))
    val trouble = certificateTrouble(obj, now)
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
        spec?.at("duration")?.text()?.let { d -> row(R.string.label_duration, listOfNotNull(raw(d), spec.at("renewBefore")?.text()?.let { txt(R.string.intg_renewed_before_end, it) }).joined(" · ")) },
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
      names.map { Entry(it) },
      // Since when it is expired is all there is to say of it.
      headline =
        if (expired) trouble?.message
        else txt(
          when {
            !ready -> if (trouble == null) R.string.state_issuing else R.string.state_not_ready
            trouble != null -> R.string.state_expiring
            else -> R.string.state_ready
          }
        ),
      problem = trouble?.message.takeIf { !expired },
      health = trouble?.health,
      links = listOfNotNull(issuer?.let { txt(R.string.link_issuer) to it }, secret?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) }),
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
    val solvers =
      conf.list("solvers").mapNotNull { s ->
        listOf("dns01", "http01").firstNotNullOfOrNull { challenge -> (s.at(challenge) as? JsonObject)?.let { c -> "$challenge ${c.keys.filter { it != "cnameStrategy" }.joinToString()}".trim() } }
      }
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
        spec?.at("duration")?.text()?.let { row(R.string.label_duration, it) },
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

  private fun issuerRef(ref: JsonElement?, ns: String?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    val kind = ref.at("kind")?.text() ?: "Issuer"
    return Ref(kind, ns.takeIf { kind != "ClusterIssuer" }, name, ref.at("group")?.text()?.ifEmpty { null } ?: GROUP)
  }

  /** The kinds of authority an issuer asks, by the field of its spec; the names of products stay as they are. */
  private val ISSUER_TYPES = listOf("acme" to raw("ACME"), "ca" to raw("CA"), "selfSigned" to txt(R.string.intg_self_signed), "vault" to raw("Vault"), "venafi" to raw("Venafi"))

  private fun readiness(ready: Boolean): Txt = txt(if (ready) R.string.state_ready else R.string.state_not_ready)
}
