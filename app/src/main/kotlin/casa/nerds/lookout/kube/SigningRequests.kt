package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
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
  const val KIND = "CertificateSigningRequest"

  /** The signer of the certificate a kubelet answers with when the API server asks it for logs and metrics. */
  const val KUBELET_SERVING = "kubernetes.io/kubelet-serving"

  /** The conditions that end the wait of a request. */
  private val DECIDED = setOf("Approved", "Denied", "Failed")

  /** The start of the name a kubelet has as a user: the name of its node follows. */
  private const val NODE_USER = "system:node:"

  /**
   * The page of [obj], among [all] the requests of the cluster; null when they could not be read. One nobody decided on
   * asks for a look once Now lists it, with the others its user waits for.
   */
  fun page(obj: JsonObject, all: List<JsonObject>?, now: Instant): KindPage {
    val conditions = ObjectFacts.conditions(obj).filter { it.status == "True" }
    fun condition(type: String) = conditions.firstOrNull { it.type == type }
    val refused = condition("Denied") ?: condition("Failed")
    val issued = !obj.text("status", "certificate").isNullOrEmpty()
    val asked = obj.text("spec", "request")?.let(::read)
    val user = obj.text("spec", "username")
    val same = if (undecided(obj)) all?.filter { undecided(it) && asker(it) == asker(obj) && it.text("metadata", "name") != obj.text("metadata", "name") } else emptyList()
    val waits = waiting(same.orEmpty() + obj, now).singleOrNull()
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
      problem = if (refused != null) listOfNotNull(refused.reason, refused.message).joinToString(": ").ifEmpty { null }?.let(::raw) else waits?.let { said(it, now) },
      health = if (refused != null) PageHealth.FAIL else if (waits != null) PageHealth.WARN else PageHealth.PENDING.takeUnless { issued },
      links = listOfNotNull(node(user)?.let { txt(R.string.link_node) to Ref("Node", null, it) }),
      lists =
        when {
          same == null -> listOf(EntryList("same", txt(R.string.list_also_requested), emptyList(), unread = listOf(KIND)))
          same.isEmpty() -> emptyList()
          else -> listOf(EntryList("same", txt(R.string.list_also_requested), same.sortedByDescending(::created).map { entry(it, now) }))
        },
    )
  }

  /** The [page] of [obj], with the requests of the cluster of [client] while it waits. */
  suspend fun page(client: KubeClient, obj: JsonObject, now: Instant): KindPage {
    val all =
      try {
        if (undecided(obj)) requests(client) else emptyList()
      } catch (_: IOException) {
        null
      }
    return page(obj, all, now)
  }

  /** How many requests of one user wait, since when, and what a machine misses without them. */
  private fun said(item: AttentionItem.WaitingRequest, now: Instant): Txt? =
    joined(
      "\n",
      plural(R.plurals.now_request_waits, item.count, item.count, ObjectFacts.age(Duration.between(Instant.parse(item.since), now))),
      if (item.signer == KUBELET_SERVING) txt(R.string.now_request_kubelet) else null,
    )

  private fun entry(request: JsonObject, now: Instant): Entry {
    val name = request.text("metadata", "name").orEmpty()
    return Entry(name, created(request)?.let { ObjectFacts.ago(it, now) }, target = Ref(KIND, null, name, GROUP))
  }

  private fun undecided(request: JsonObject): Boolean = request.list("status", "conditions").none { it.text("type") in DECIDED }

  private fun created(request: JsonObject): Instant? = request.text("metadata", "creationTimestamp")?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** Who asks, and whom: a kubelet asks one signer for the certificate it serves, another for the one it is known by. */
  private fun asker(request: JsonObject): Pair<String, String> = request.text("spec", "username").orEmpty() to request.text("spec", "signerName").orEmpty()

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
      .filter(::undecided)
      .mapNotNull { r -> created(r)?.let { it to r } }
      .groupBy { (_, r) -> asker(r) }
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
      waiting(requests(kube), now)
    } catch (e: KubeApiException) {
      if (e.code == 403 || e.code == 404) emptyList() else throw e
    }

  private suspend fun requests(client: KubeClient): List<JsonObject> = client.raw("/apis/$GROUP/v1/certificatesigningrequests").list("items").mapNotNull { it as? JsonObject }

  /** The request of [encoded], a PEM block in base64; null when it does not read as one. */
  private fun read(encoded: String): PKCS10CertificationRequest? =
    runCatching { PEMParser(StringReader(Base64.getDecoder().decode(encoded).decodeToString())).use { it.readObject() } as? PKCS10CertificationRequest }.getOrNull()
}
