package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.FormCustom
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Named
import casa.nerds.lookout.kube.Naming
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ReasonClass
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The lists of cert-manager Now reads, as JSON: the certificates, and by kind the [issuers] that sign them. */
data class CertManagerLists(val certificates: List<JsonObject>, val issuers: List<Pair<String, List<JsonObject>>> = emptyList())

/** The issuers that are not Ready, and the Certificates that are not Ready, expired, or close to their end and not renewed. */
object CertManagerModule : IntegrationModule<CertManagerLists> {
  private const val CERTIFICATE = "Certificate"
  private const val PLURAL = "certificates"
  private const val ISSUER = "Issuer"
  private const val CLUSTER_ISSUER = "ClusterIssuer"
  private const val REQUEST = "CertificateRequest"

  override val kind = IntegrationKind.CERT_MANAGER

  override val known = Known.each(IntegrationPages.CERT_MANAGER, listOf("v1"), CERTIFICATE, ISSUER, CLUSTER_ISSUER, REQUEST)

  override val searched = listOf(ResourceType(CERTIFICATE, IntegrationPages.CERT_MANAGER, "v1", PLURAL, namespaced = true))

  override val lists = setOf(Listed(IntegrationPages.CERT_MANAGER, PLURAL), Listed(IntegrationPages.CERT_MANAGER, "issuers"), Listed(IntegrationPages.CERT_MANAGER, "clusterissuers", namespaced = false))

  override val watched = mapOf(IntegrationPages.CERT_MANAGER to setOf(CERTIFICATE, ISSUER, CLUSTER_ISSUER))

  override val reasonClass = ReasonClass.CERTIFICATE

  /** The issuers of the cluster are offered for what they sign, each with its kind. */
  private val issued = Naming("issuerRef.name" to listOf(CLUSTER_ISSUER, ISSUER).map { Named(it, IntegrationPages.CERT_MANAGER, sets = mapOf("kind" to it)) })

  override fun form(group: String, kind: String): FormCustom? = issued.takeIf { group == IntegrationPages.CERT_MANAGER && (kind == CERTIFICATE || kind == REQUEST) }

  /** Each kind is read on its own: credentials of one namespace may not list the ClusterIssuers. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): CertManagerLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val certificates = async { kept(kinds, kube, versionOf, IntegrationPages.CERT_MANAGER, CERTIFICATE, PLURAL) }
    val issuers =
      listOf(
        async { ISSUER to kept(kinds, kube, versionOf, IntegrationPages.CERT_MANAGER, ISSUER, "issuers") },
        async { CLUSTER_ISSUER to kept(kinds, kube, versionOf, IntegrationPages.CERT_MANAGER, CLUSTER_ISSUER, "clusterissuers", namespaced = false) },
      )
    CertManagerLists(certificates.await(), issuers.awaitAll()).also { kinds.check() }
  }

  /**
   * Failing first; of the same severity the issuers, which hold back every certificate they sign.
   * One that is listed stands for the certificates that wait for their first issuance from it:
   * cert-manager says of those only that they are being issued.
   */
  override fun problems(read: CertManagerLists, now: Instant): List<AttentionItem.OfModule> {
    val issuers = read.issuers.flatMap { (kind, items) -> Attention.troubled(items) { IntegrationPages.issuerTrouble(it, now) }.map { (namespace, name, t) -> issuer(kind, namespace, name, t.message) } }
    val waiting = read.certificates.groupBy(IntegrationPages::certificateWaitsFor) { o -> Attention.named(o).let { (namespace, name) -> Subject(CERTIFICATE, namespace, name) } }
    val listed = issuers.map { item -> waiting[Subject(item.kind, item.namespace, item.name)].orEmpty().let { item.copy(holds = it.size, standsFor = it) } }
    val told = listed.flatMapTo(HashSet()) { it.standsFor }
    val certificates =
      Attention.troubled(read.certificates) { IntegrationPages.certificateTrouble(it, now) }
        .filter { (namespace, name) -> Subject(CERTIFICATE, namespace, name) !in told }
        .map { (namespace, name, t) -> item(namespace, name, t.message, t.failing) }
    return (listed + certificates).sortedBy { it.severity }
  }

  internal fun item(namespace: String, name: String, message: Txt, failing: Boolean) =
    AttentionItem.OfModule(kind, CERTIFICATE, IntegrationPages.CERT_MANAGER, namespace, name, message, failing, if (failing) Reason.FAILING else Reason.EXPIRING)

  /** An issuer of [kind], a ClusterIssuer in no [namespace]. */
  internal fun issuer(kind: String, namespace: String, name: String, message: Txt) =
    AttentionItem.OfModule(this.kind, kind, IntegrationPages.CERT_MANAGER, namespace, name, message, failing = true, Reason.ISSUER)

  override fun endsAhead(read: CertManagerLists, now: Instant): List<ComingUp.Certificate> =
    read.certificates
      .mapNotNull { c ->
        val ends = time(c, "notAfter") ?: return@mapNotNull null
        if (Duration.between(now, ends) > QuietNow.CERTIFICATE_AHEAD || IntegrationPages.certificateTrouble(c, now) != null) return@mapNotNull null
        val (namespace, name) = Attention.named(c)
        ComingUp.Certificate(namespace, name, ends, time(c, "renewalTime")?.takeIf { it.isAfter(now) }, IntegrationPages.CERT_MANAGER)
      }
      .sortedWith(compareBy({ it.ends }, { it.namespace }, { it.name }))

  private fun time(certificate: JsonObject, field: String): Instant? = certificate.at("status", field)?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == IntegrationPages.CERT_MANAGER && kind == CERTIFICATE) CertManagerWrites.actions(obj, path) else emptyList()

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != IntegrationPages.CERT_MANAGER -> null
      kind == CERTIFICATE -> IntegrationPages.certificate(obj, now)
      kind == "Issuer" || kind == "ClusterIssuer" -> IntegrationPages.issuer(obj)
      kind == "CertificateRequest" -> IntegrationPages.certificateRequest(obj)
      else -> null
    }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.ISSUER -> R.string.now_group_issuers
      Reason.FAILING -> R.string.now_group_certificates_failing
      else -> R.string.now_group_certificates_expiring
    }
}
