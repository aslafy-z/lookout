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

  @Suppress("UNUSED_PARAMETER")
  fun waiting(requests: List<JsonObject>, now: Instant): List<AttentionItem.WaitingRequest> = emptyList()

  @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.WaitingRequest> = emptyList()

  /** The request of [encoded], a PEM block in base64; null when it does not read as one. */
  private fun read(encoded: String): PKCS10CertificationRequest? =
    runCatching { PEMParser(StringReader(Base64.getDecoder().decode(encoded).decodeToString())).use { it.readObject() } as? PKCS10CertificationRequest }.getOrNull()
}
