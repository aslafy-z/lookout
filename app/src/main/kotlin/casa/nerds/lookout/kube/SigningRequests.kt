package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.StringReader
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.pkcs.PKCS10CertificationRequest

/** The page of a CertificateSigningRequest: who asks the cluster for a certificate, for which names, and where it stands. */
object SigningRequests {
  const val GROUP = "certificates.k8s.io"

  /** The signer of the certificate a kubelet answers with when the API server asks it for logs and metrics. */
  const val KUBELET_SERVING = "kubernetes.io/kubelet-serving"

  /** The conditions that end the wait of a request. */
  private val DECIDED = setOf("Approved", "Denied", "Failed")

  /** The start of the name a kubelet has as a user: the name of its node follows. */
  private const val NODE_USER = "system:node:"

  fun page(obj: JsonObject): KindPage {
    val conditions = ObjectFacts.conditions(obj).filter { it.status == "True" }
    fun condition(type: String) = conditions.firstOrNull { it.type == type }
    val refused = condition("Denied") ?: condition("Failed")
    val issued = !obj.text("status", "certificate").isNullOrEmpty()
    val asked = obj.text("spec", "request")?.let(::read)
    val user = obj.text("spec", "username")
    fun subject(field: ASN1ObjectIdentifier) = asked?.subject?.getRDNs(field).orEmpty().map { IETFUtils.valueToString(it.first.value) }.takeIf { it.isNotEmpty() }?.joinToString()
    return KindPage(
      rows =
        listOfNotNull(
          user?.let { row(R.string.label_requested_by, it) },
          subject(BCStyle.CN)?.let { row(R.string.label_common_name, it) },
          // A client certificate gives the rights of its groups.
          subject(BCStyle.O)?.let { row(R.string.list_groups, it) },
          asked?.let(::names)?.takeIf { it.isNotEmpty() }?.let { row(R.string.list_names, it.joinToString()) },
          obj.text("spec", "signerName")?.let { row(R.string.label_signer, it) },
          obj.list("spec", "usages").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_usages, it.joinToString()) },
          obj.text("spec", "expirationSeconds")?.toLongOrNull()?.let { row(R.string.label_duration, ObjectFacts.age(Duration.ofSeconds(it))) },
        ),
      headline =
        txt(
          when {
            refused?.type == "Denied" -> R.string.state_denied
            refused != null -> R.string.state_failed
            issued -> R.string.state_issued
            condition("Approved") != null -> R.string.intg_approved_not_issued
            else -> R.string.intg_waiting_for_approval
          }
        ),
      problem = refused?.let { c -> listOfNotNull(c.reason, c.message).joinToString(": ").ifEmpty { null }?.let(::raw) },
      health = if (refused != null) PageHealth.FAIL else PageHealth.PENDING.takeUnless { issued },
      links = listOfNotNull(node(user)?.let { txt(R.string.link_node) to Ref("Node", null, it) }),
    )
  }

  /** The DNS names and addresses [request] asks for; none when its extensions do not read. */
  private fun names(request: PKCS10CertificationRequest): List<String> = runCatching { ServedCertificate.alternativeNames(request.requestedExtensions) }.getOrDefault(emptyList())

  /** The machine whose kubelet is the [user] of the API server; null for any other user. */
  fun node(user: String?): String? = user?.takeIf { it.startsWith(NODE_USER) }?.removePrefix(NODE_USER)

  /**
   * Of [requests], those nobody decided on, one item per user and signer: a kubelet asks again
   * every few minutes. Listed once the first is [Attention.REQUEST_GRACE] old, the oldest first.
   */
  fun waiting(requests: List<JsonObject>, now: Instant): List<AttentionItem.WaitingRequest> =
    requests
      .filter { it.list("status", "conditions").none { c -> c.text("type") in DECIDED } }
      .mapNotNull { r -> r.text("metadata", "creationTimestamp")?.let { at -> runCatching { Instant.parse(at) }.getOrNull() }?.let { it to r } }
      .groupBy { (_, r) -> r.text("spec", "username").orEmpty() to r.text("spec", "signerName").orEmpty() }
      .mapNotNull { (by, asked) ->
        val first = asked.minOf { (at, _) -> at }
        if (Duration.between(first, now) < Attention.REQUEST_GRACE) return@mapNotNull null
        val newest = asked.maxBy { (at, _) -> at }.second
        first to AttentionItem.WaitingRequest(by.first, by.second, newest.text("metadata", "name").orEmpty(), asked.size, first.toString())
      }
      .sortedBy { (first, _) -> first }
      .map { (_, item) -> item }

  /** The requests that wait in the cluster of [kube]; none where the credentials may not list them. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.WaitingRequest> =
    try {
      waiting(kube.raw("/apis/$GROUP/v1/certificatesigningrequests").list("items").mapNotNull { it as? JsonObject }, now)
    } catch (e: KubeApiException) {
      if (e.code == 403 || e.code == 404) emptyList() else throw e
    }

  /** The request of [encoded], a PEM block in base64; null when it does not read as one. */
  private fun read(encoded: String): PKCS10CertificationRequest? =
    runCatching { PEMParser(StringReader(Base64.getDecoder().decode(encoded).decodeToString())).use { it.readObject() } as? PKCS10CertificationRequest }.getOrNull()
}
