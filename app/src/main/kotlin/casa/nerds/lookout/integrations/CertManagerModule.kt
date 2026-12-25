package casa.nerds.lookout.integrations

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.FormCustom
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
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The lists of cert-manager Now reads, as JSON: the certificates, by kind the [issuers] that sign them, and the ACME [challenges] when a certificate has a trouble they may explain. */
data class CertManagerLists(val certificates: List<JsonObject>, val issuers: List<Pair<String, List<JsonObject>>> = emptyList(), val challenges: List<JsonObject> = emptyList())

/** The issuers that are not Ready, and the Certificates that are not Ready, expired or not renewed. */
object CertManagerModule : IntegrationModule<CertManagerLists> {
  private const val CERTIFICATE = "Certificate"
  private const val PLURAL = "certificates"
  private const val ISSUER = "Issuer"
  private const val CLUSTER_ISSUER = "ClusterIssuer"
  private const val REQUEST = "CertificateRequest"

  override val kind = IntegrationKind.CERT_MANAGER

  override val known = Known.each(CertManagerPages.GROUP, listOf("v1"), CERTIFICATE, ISSUER, CLUSTER_ISSUER, REQUEST) + Known.each(CertManagerAcme.GROUP, listOf("v1"), CertManagerAcme.CHALLENGE)

  override val searched = listOf(ResourceType(CERTIFICATE, CertManagerPages.GROUP, "v1", PLURAL, namespaced = true))

  override val lists = setOf(Listed(CertManagerPages.GROUP, PLURAL), Listed(CertManagerPages.GROUP, "issuers"), Listed(CertManagerPages.GROUP, "clusterissuers", namespaced = false))

  override val watched = mapOf(CertManagerPages.GROUP to setOf(CERTIFICATE, ISSUER, CLUSTER_ISSUER))

  override val reasonClass = ReasonClass.CERTIFICATE

  /** The issuers of the cluster are offered for what they sign, each with its kind. */
  private val issued = Naming("issuerRef.name" to listOf(CLUSTER_ISSUER, ISSUER).map { Named(it, CertManagerPages.GROUP, sets = mapOf("kind" to it)) })

  override fun form(group: String, kind: String): FormCustom? = issued.takeIf { group == CertManagerPages.GROUP && (kind == CERTIFICATE || kind == REQUEST) }

  /** Each kind is read on its own: credentials of one namespace may not list the ClusterIssuers. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): CertManagerLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val certificates = async { kept(kinds, kube, versionOf, CertManagerPages.GROUP, CERTIFICATE, PLURAL) }
    val issuers =
      listOf(
        async { ISSUER to kept(kinds, kube, versionOf, CertManagerPages.GROUP, ISSUER, "issuers") },
        async { CLUSTER_ISSUER to kept(kinds, kube, versionOf, CertManagerPages.GROUP, CLUSTER_ISSUER, "clusterissuers", namespaced = false) },
      )
    val read = certificates.await()
    val now = Instant.now()
    val challenges = if (read.any { CertManagerPages.certificateTrouble(it, now) != null }) challengesOf(kube, versionOf) else emptyList()
    CertManagerLists(read, issuers.awaitAll(), challenges).also { kinds.check() }
  }

  /** The Challenges of the cluster, there only while an ACME authority is asked: none when they cannot be read, the certificates then say what they know. */
  private suspend fun challengesOf(kube: KubeClient, versionOf: VersionOf): List<JsonObject> =
    try {
      IntegrationReads.listed(kube, versionOf, CertManagerAcme.GROUP, CertManagerAcme.CHALLENGE, CertManagerAcme.CHALLENGES)
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      emptyList()
    }

  /**
   * Failing first; of the same severity the issuers, which hold back every certificate they sign.
   * One that is listed stands for the certificates that wait for their first issuance from it:
   * cert-manager says of those only that they are being issued.
   */
  override fun problems(read: CertManagerLists, now: Instant): List<AttentionItem.OfModule> {
    val issuers = read.issuers.flatMap { (kind, items) -> Attention.troubled(items) { CertManagerPages.issuerTrouble(it, now) }.map { (namespace, name, t) -> issuer(kind, namespace, name, t.message) } }
    val waiting = read.certificates.groupBy(CertManagerPages::certificateWaitsFor) { o -> Attention.named(o).let { (namespace, name) -> Subject(CERTIFICATE, namespace, name) } }
    val listed = issuers.map { item -> waiting[Subject(item.kind, item.namespace, item.name)].orEmpty().let { item.copy(holds = it.size, standsFor = it) } }
    val told = listed.flatMapTo(HashSet()) { it.standsFor }
    val certificates =
      Attention.troubled(read.certificates) { CertManagerPages.certificateTrouble(it, now, read.challenges) }
        .filter { (namespace, name) -> Subject(CERTIFICATE, namespace, name) !in told }
        .map { (namespace, name, t) -> item(namespace, name, t.message, t.failing) }
    return (listed + certificates).sortedBy { it.severity }
  }

  internal fun item(namespace: String, name: String, message: Txt, failing: Boolean) =
    AttentionItem.OfModule(kind, CERTIFICATE, CertManagerPages.GROUP, namespace, name, message, failing, if (failing) Reason.FAILING else Reason.EXPIRING)

  /** An issuer of [kind], a ClusterIssuer in no [namespace]. */
  internal fun issuer(kind: String, namespace: String, name: String, message: Txt) =
    AttentionItem.OfModule(this.kind, kind, CertManagerPages.GROUP, namespace, name, message, failing = true, Reason.ISSUER)

  override fun endsAhead(read: CertManagerLists, now: Instant): List<ComingUp.Certificate> =
    read.certificates
      .mapNotNull { c ->
        val ends = time(c, "notAfter") ?: return@mapNotNull null
        if (Duration.between(now, ends) > QuietNow.CERTIFICATE_AHEAD || CertManagerPages.certificateTrouble(c, now) != null) return@mapNotNull null
        val (namespace, name) = Attention.named(c)
        ComingUp.Certificate(namespace, name, ends, time(c, "renewalTime")?.takeIf { it.isAfter(now) }, CertManagerPages.GROUP)
      }
      .sortedWith(compareBy({ it.ends }, { it.namespace }, { it.name }))

  private fun time(certificate: JsonObject, field: String): Instant? = certificate.at("status", field)?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == CertManagerPages.GROUP && kind == CERTIFICATE) CertManagerWrites.actions(obj, path) else emptyList()

  /** Where cert-manager writes, on a Secret it fills, the Certificate it is of. */
  private const val MADE_FOR = "cert-manager.io/certificate-name"

  override val renews = MADE_FOR

  /** What asks cert-manager for the certificates of an Ingress, each named after its Secret. */
  private val ASKS = listOf("cert-manager.io/issuer", "cert-manager.io/cluster-issuer", "kubernetes.io/tls-acme")

  /** The Certificates behind a Secret or an Ingress: they say why it is over, and are what is renewed. */
  override fun marked(obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: CertManagerLists?): List<ModuleLink> {
    val namespace = obj.namespace ?: return emptyList()
    if (!on(kind)) return emptyList()
    val names =
      when {
        group.isEmpty() && obj.kind == "Secret" -> listOfNotNull(obj.annotations[MADE_FOR])
        group == "networking.k8s.io" && obj.kind == "Ingress" && ASKS.any(obj.annotations::containsKey) -> obj.raw.list("spec", "tls").mapNotNull { it.text("secretName") }.distinct()
        else -> emptyList()
      }
    return names.map { ModuleLink(txt(R.string.link_certificate), it, ObjectKey(CERTIFICATE, namespace, it, CertManagerPages.GROUP), check = kind) }
  }

  /** The Certificates that are to fill a Secret the cluster lacks: their page says what they wait for. */
  override fun makers(kind: String, namespace: String, name: String, read: CertManagerLists?): List<ModuleLink> =
    if (kind != "Secret") emptyList()
    else
      read?.certificates.orEmpty()
        .filter { it.text("metadata", "namespace") == namespace && it.text("spec", "secretName") == name }
        .map { c -> Attention.named(c).second.let { ModuleLink(txt(R.string.link_certificate), it, ObjectKey(CERTIFICATE, namespace, it, CertManagerPages.GROUP)) } }

  override fun holds(target: NavKey, read: CertManagerLists?): Boolean = target is ObjectKey && read?.certificates.orEmpty().any { Attention.named(it) == (target.namespace to target.name) }

  /** A Certificate that is issued says all there is to say; for another one, its last request and the challenges of its names are read. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    val namespace = of.namespace
    if (of.group != CertManagerPages.GROUP || of.kind != CERTIFICATE || namespace == null) return@coroutineScope null
    val obj = of.json()
    val now = Instant.now()
    if (!CertManagerPages.unsettled(obj)) return@coroutineScope CertManagerPages.certificate(obj, now)
    val requests = async { IntegrationReads.labelled(kube, versionOf, CertManagerPages.GROUP, REQUEST, "certificaterequests", namespace) }
    val challenges = async { IntegrationReads.labelled(kube, versionOf, CertManagerAcme.GROUP, CertManagerAcme.CHALLENGE, CertManagerAcme.CHALLENGES, namespace) }
    CertManagerPages.certificate(obj, now, CertManagerPages.Issuance(last(requests.await(), of.name), challenges.await()))
  }

  /** The newest of [requests] made for the Certificate [name]. */
  private fun last(requests: List<JsonObject>, name: String): String? =
    requests.filter { r -> r.list("metadata", "ownerReferences").any { it.text("kind") == CERTIFICATE && it.text("name") == name } }.maxByOrNull { it.text("metadata", "creationTimestamp").orEmpty() }?.text("metadata", "name")

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group == CertManagerAcme.GROUP && kind == CertManagerAcme.CHALLENGE -> CertManagerAcme.challenge(obj)
      group != CertManagerPages.GROUP -> null
      kind == CERTIFICATE -> CertManagerPages.certificate(obj, now)
      kind == "Issuer" || kind == "ClusterIssuer" -> CertManagerPages.issuer(obj)
      kind == "CertificateRequest" -> CertManagerPages.certificateRequest(obj)
      else -> null
    }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.ISSUER -> R.string.now_group_issuers
      Reason.FAILING -> R.string.now_group_certificates_failing
      else -> R.string.now_group_certificates_expiring
    }
}
